package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.ComponentActivity;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import static com.zoffcc.applications.trifa.BubbleRows.frames;
import static com.zoffcc.applications.trifa.BubbleRows.framesOnTheClock;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (APP-13 a11, docs/SPOKEN.md section 4, "The message the person went to"): a quote tapped, the way back to
 * its reply and a step of a search bring the message to the middle of the log, where it glows (ReplyTargetJump). The
 * quote went with its row, and TalkBack's focus on it with it to nowhere; the down button, Up and Down kept it, and the
 * message the person asked for went unheard. Now the message takes the focus as it glows, where TalkBack's focus stood
 * on what was pressed (ReplyTargetJump.follow): the entry of its row, which speaks for it, not the date over it. A
 * press with the focus elsewhere or with no screen reader, a message brought up by no press (the strip of a pinned
 * message, the gallery's way back, a search as its query is typed), a jump a later one stopped and a chat not in front
 * move none, and nothing is announced. The list of what a search found and the chats' down button need the app's
 * resources, which the unit tests do not load: they are wired in their sources (ReplyTargetFocusWiringTest).
 */
@RunWith(RobolectricTestRunner.class)
// Each Android from 11 to 14 the suite runs (12 as 12L): where a focus goes is the framework's. The graphics are
// Robolectric's default (LEGACY), as those of RetryFocusTest on the same four: the one JVM of the suite has these
// sandboxes already, while NATIVE ones on 11 and 12L were this class's alone, each an Android of its own in the heap.
@Config(sdk = {30, 32, 33, 34})
public class ReplyTargetFocusTest
{
    private static final int WIDTH = 400;
    private static final int HEIGHT = 800;
    private static final int ROW = 100;
    private static final int ROWS = 40;
    /** The reply on screen whose quote is tapped. */
    private static final int REPLY = 3;
    /** A message folded into the row before it (a caption, an item of an album): no height of its own. */
    private static final int FOLDED = 22;
    /**
     * A message past the two screens of rows a glide lays out at its first frame, short of the jump of GLIDE_ROWS: the
     * glide seeks it for some frames before it finds it, lights it and gives the focus.
     */
    private static final int SOUGHT = 19;
    /** A message on the screen already, a few rows under its reply: the glide has it from its start. */
    private static final int SHOWN = 6;

    /** A chat: a screen with a life of its own, which AirChatSpeech.open asks. */
    public static class Chat extends ComponentActivity
    {
    }

    private ActivityController<Chat> screen;
    private AccessibilityManager accessibility;
    private RecyclerView list;
    /** The down button of the chat, over the log, as its way back to a reply goes (scroll_to_bottom). */
    private Button down;
    private ChatSearchSession.Bar bar;
    /** The message the quote of the reply names: its row. */
    private int quoted = 15;
    /** The controls TalkBack's focus came to, in turn, by what they say. */
    private final List<String> focused = new ArrayList<>();
    /** Every announcement of the screen. */
    private final List<String> announced = new ArrayList<>();
    /**
     * The list of the test before, on this SDK. A list on a window is held by the GapWorker of its thread (a
     * ThreadLocal of RecyclerView) till its window lets it go, and Robolectric runs every test of an SDK on one thread
     * of its own, which lives as long as the JVM: a screen left open kept its list, and through it its whole test
     * (the activity, the application, their resources and themes), in the heap.
     */
    private static WeakReference<RecyclerView> listBefore = new WeakReference<>(null);

    @Before
    public void setUp()
    {
        final Context app = ApplicationProvider.getApplicationContext();
        accessibility = (AccessibilityManager) app.getSystemService(Context.ACCESSIBILITY_SERVICE);
        AppLockHelper.markProcessUnlocked();
        final RecyclerView before = listBefore.get();
        assertTrue("the list of the test before is still attached", (before == null) || !before.isAttachedToWindow());
    }

    @After
    public void tearDown()
    {
        shadowOf(accessibility).setTouchExplorationEnabled(false);
        shadowOf(accessibility).setEnabled(false);
        // Closed, the screen takes its window away, and the list goes out of the GapWorker of the thread (listBefore).
        if (screen != null)
        {
            screen.pause().stop().destroy();
        }
    }

    // A window of Robolectric is not shown, and ViewRootImpl takes TalkBack's focus off a window not shown at its next
    // traversal (as RetryFocusTest says): a focus is put on a control right before its press, and the events tell
    // where it went.

    // ---- a quote ----

    @Test
    public void the_message_a_quote_with_talkbacks_focus_brings_up_takes_it_as_it_glows()
    {
        open();
        spoken();
        final View quote = quoteOf(REPLY);
        assertTrue(quote.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();

        // TalkBack's double tap on the quote.
        assertTrue(quote.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
        glowsAt(15);
        frames(3);

        assertEquals("the message's entry, not the date over it, and no other", List.of("Message 15"), focused);
        assertEquals("nothing announced", List.of(), announced);
    }

    @Test
    public void a_message_far_off_takes_it_after_the_jump_and_the_glide()
    {
        quoted = 35;
        open();
        spoken();
        final View quote = quoteOf(REPLY);
        assertTrue(quote.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();

        assertTrue(quote.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
        glowsAt(35);
        frames(3);

        assertEquals(List.of("Message 35"), focused);
        assertEquals(List.of(), announced);
    }

    @Test
    public void a_message_folded_into_the_row_before_it_gives_it_to_that_row()
    {
        quoted = FOLDED;
        open();
        spoken();
        final View quote = quoteOf(REPLY);
        assertTrue(quote.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();

        assertTrue(quote.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
        glowsAt(FOLDED - 1);
        frames(3);

        assertEquals("the row that shows it, as it glows", List.of("Message " + (FOLDED - 1)), focused);
    }

    // ---- the way back, and the steps of a search ----

    @Test
    public void the_way_back_with_talkbacks_focus_on_the_down_button_gives_it_to_the_reply()
    {
        open();
        list.scrollToPosition(ROWS - 1);
        frames(5);
        spoken();
        assertTrue(down.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();

        assertTrue(down.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
        glowsAt(REPLY);
        frames(3);

        assertEquals(List.of("Message " + REPLY), focused);
        assertEquals(List.of(), announced);
    }

    @Test
    public void a_step_of_a_search_gives_it_to_the_message_and_its_query_as_typed_moves_none()
    {
        open();
        spoken();
        final ChatSearchSession<Integer> search = search();
        search.open();
        search.ask("Message");
        frames((int) (ChatSearchSession.DELAY_MS / 16) + 2);
        // As typed, the newest found comes up, and the focus stays where it was (the field).
        glowsAt(ROWS - 1);
        frames(3);
        assertEquals("a query as typed moves none", List.of(), focused);
        assertTrue(bar.older.isEnabled());
        assertTrue(bar.older.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();

        // Up: the message before it.
        assertTrue(bar.older.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
        glowsAt(ROWS - 2);
        frames(3);

        assertEquals(List.of("Message " + (ROWS - 2)), focused);
        assertEquals(List.of(), announced);
        search.close();
    }

    // ---- what moves none ----

    @Test
    public void a_press_with_talkbacks_focus_elsewhere_moves_none()
    {
        open();
        spoken();
        // TalkBack's focus on the reply's own entry, and the quote pressed otherwise (a keyboard, a switch).
        assertTrue(entryOf(REPLY).performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();

        assertTrue(quoteOf(REPLY).performClick());
        glowsAt(15);
        frames(3);

        assertEquals(List.of(), focused);
    }

    @Test
    public void a_finger_with_no_screen_reader_moves_none()
    {
        open();

        assertTrue(quoteOf(REPLY).performClick());
        glowsAt(15);
        frames(3);

        assertEquals(List.of(), focused);
        assertFalse(entryOf(15).createAccessibilityNodeInfo().isAccessibilityFocused());
    }

    @Test
    public void a_message_brought_up_by_no_press_takes_none()
    {
        open();
        spoken();
        assertTrue(quoteOf(REPLY).performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();

        // The strip of a pinned message, the gallery's way back: no press of a control of the log.
        ReplyTargetJump.show(list, 15);
        glowsAt(15);
        frames(3);

        assertEquals(List.of(), focused);
    }

    @Test
    public void a_jump_a_later_one_stops_gives_none_and_the_later_one_gives_it()
    {
        quoted = SOUGHT;
        open();
        spoken();
        final View quote = quoteOf(REPLY);
        assertTrue(quote.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();
        assertTrue(quote.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
        frames(1);
        assertEquals("the glide still seeks the quoted message", List.of(), focused);
        // The down button, pressed while the log still glides to the quoted message.
        assertTrue(down.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();

        assertTrue(down.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
        glowsAt(REPLY);
        frames(3);

        assertFalse("the jump it stopped gives none", focused.contains("Message " + SOUGHT));
        assertEquals(List.of("Message " + REPLY), focused);
    }

    @Test
    public void a_jump_by_no_press_after_a_pressed_one_leaves_both_without_it()
    {
        quoted = SOUGHT;
        open();
        spoken();
        final View quote = quoteOf(REPLY);
        assertTrue(quote.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();
        assertTrue(quote.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
        frames(1);
        assertEquals("the glide still seeks the quoted message", List.of(), focused);

        // The search as its query is typed, while the log still glides to the quoted message.
        ReplyTargetJump.show(list, 25);
        glowsAt(25);
        frames(3);

        assertEquals(List.of(), focused);
    }

    @Test
    public void a_jump_to_a_message_on_the_screen_a_later_one_stops_at_once_gives_none()
    {
        quoted = SHOWN;
        open();
        spoken();
        final View quote = quoteOf(REPLY);
        assertTrue(quote.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        assertTrue(quote.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
        // The down button, pressed before the glide's first frame: the message it went to is laid out, not lit yet.
        assertTrue(down.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();

        assertTrue(down.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
        glowsAt(REPLY);
        frames(3);

        assertEquals(List.of("Message " + REPLY), focused);
    }

    @Test
    public void a_jump_to_a_message_on_the_screen_a_jump_by_no_press_stops_at_once_leaves_it_without()
    {
        quoted = SHOWN;
        open();
        spoken();
        final View quote = quoteOf(REPLY);
        assertTrue(quote.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();
        assertTrue(quote.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));

        // The gallery's way back, before the glide's first frame.
        ReplyTargetJump.show(list, 25);
        glowsAt(25);
        frames(3);

        assertEquals(List.of(), focused);
    }

    @Test
    public void with_the_chat_behind_another_screen_nothing_moves_then_or_after()
    {
        open();
        spoken();
        final View quote = quoteOf(REPLY);
        assertTrue(quote.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();
        assertTrue(quote.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
        screen.pause();
        assertFalse("the chat not in front", AirChatSpeech.open(list));

        glowsAt(15);
        frames(3);
        screen.resume();
        frames(10);

        assertEquals(List.of(), focused);
    }

    @Test
    public void a_log_not_shown_takes_none()
    {
        open();
        spoken();
        final View quote = quoteOf(REPLY);
        assertTrue(quote.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();
        assertTrue(quote.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
        // Covered as the list of what a search found covers it (ChatSearchList.coverSiblings).
        list.setVisibility(View.INVISIBLE);

        glowsAt(15);
        frames(3);

        assertEquals(List.of(), focused);
    }

    // ---- the chat ----

    /**
     * A chat of {@code ROWS} messages on a window, shown from its first, under the bar of a search and the down button.
     * Each row as air_entry_text builds it: the day over it, a heading; its entry, which speaks for the message; the
     * quote of the reply in it, a control of its own whose tap goes to the message it names (ReplyReturn.tap). The
     * down button goes back to the reply, as the way back does (scroll_to_bottom, ReplyTargetJump.follow).
     */
    private void open()
    {
        framesOnTheClock();
        screen = Robolectric.buildActivity(Chat.class).setup();
        final Context context = screen.get();
        list = new RecyclerView(context);
        listBefore = new WeakReference<>(list);
        list.setLayoutManager(new LinearLayoutManager(context));
        list.setAdapter(new Rows(BubbleTokens.context(context, 1f)));
        down = new Button(context);
        down.setText("To the newest");
        down.setAccessibilityDelegate(recorder());
        down.setOnClickListener(v -> ReplyTargetJump.follow(v, () -> {
            ReplyTargetJump.show(list, REPLY);
            return true;
        }));
        final LinearLayout steps = new LinearLayout(context);
        final ImageButton older = new ImageButton(context);
        older.setContentDescription("Up");
        older.setAccessibilityDelegate(recorder());
        final ImageButton newer = new ImageButton(context);
        newer.setContentDescription("Down");
        newer.setAccessibilityDelegate(recorder());
        final TextView counter = new TextView(context);
        steps.addView(counter);
        steps.addView(older);
        steps.addView(newer);
        bar = new ChatSearchSession.Bar(steps, counter, older, newer, "%1$d of %2$d", "Nothing found");
        final LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(down);
        root.addView(list, new LinearLayout.LayoutParams(WIDTH, HEIGHT));
        root.addView(steps);
        screen.get().setContentView(root);
        // The window's first pass, on the clock of the frames, attaches it; then it takes the focus of the window.
        frames(2);
        screen.windowFocusChanged(true);
        frames(5);
        assertTrue("the chat in front", AirChatSpeech.open(list));
    }

    /** The search of the chat, its bar under the log: each message's words are "Message" and its row. */
    private ChatSearchSession<Integer> search()
    {
        return new ChatSearchSession<>(new ChatSearchSession.Host<Integer>()
        {
            @Override
            public List<Integer> messages()
            {
                final List<Integer> all = new ArrayList<>();
                for (int i = 0; i < ROWS; i++)
                {
                    all.add(i);
                }
                return all;
            }

            @Override
            public long idOf(final Integer message)
            {
                return message;
            }

            @Override
            public String sourceOf(final Integer message)
            {
                return "Message " + message;
            }

            @Override
            public String wordsOf(final Integer message)
            {
                return "Message " + message;
            }

            @Override
            public void bringUp(final long id)
            {
                ReplyTargetJump.show(list, (int) id);
            }

            @Override
            public void highlight(@Nullable final String query)
            {
            }
        }, new Handler(Looper.getMainLooper()), Runnable::run, bar);
    }

    /** TalkBack on: touch exploration, as a screen reader asks it. */
    private void spoken()
    {
        shadowOf(accessibility).setEnabled(true);
        shadowOf(accessibility).setTouchExplorationEnabled(true);
    }

    private View quoteOf(final int position)
    {
        return list.findViewHolderForAdapterPosition(position).itemView.findViewWithTag("quote");
    }

    private View entryOf(final int position)
    {
        return AirBubbleRow.of(list.findViewHolderForAdapterPosition(position).itemView);
    }

    /** Frames until the row at {@code position} glows, as the jump that brings it up ends. */
    private void glowsAt(final int position)
    {
        for (int i = 0; i < 300; i++)
        {
            frames(1);
            final RecyclerView.ViewHolder row = list.findViewHolderForAdapterPosition(position);
            final AirBubbleLayout bubble = (row == null) ? null : AirMenuHighlightUi.shape(row.itemView);
            if ((bubble != null) && (bubble.ground().selected() > 0f))
            {
                return;
            }
        }
        throw new AssertionError("never glows: " + position);
    }

    /** What each view of a row and the bar tells: where TalkBack's focus came, by what it says, and announcements. */
    private View.AccessibilityDelegate recorder()
    {
        return new View.AccessibilityDelegate()
        {
            @Override
            public void sendAccessibilityEventUnchecked(@NonNull final View host,
                                                        @NonNull final AccessibilityEvent event)
            {
                final CharSequence said = (host instanceof TextView) && (host.getContentDescription() == null)
                                          ? ((TextView) host).getText() : host.getContentDescription();
                if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
                {
                    focused.add(String.valueOf(said));
                }
                else if (event.getEventType() == AccessibilityEvent.TYPE_ANNOUNCEMENT)
                {
                    announced.add(String.valueOf(said));
                }
                super.sendAccessibilityEventUnchecked(host, event);
            }
        };
    }

    private final class Rows extends RecyclerView.Adapter<RecyclerView.ViewHolder>
    {
        private final Context context;

        Rows(final Context context)
        {
            this.context = context;
        }

        @Override
        public int getItemViewType(final int position)
        {
            return (position == FOLDED) ? 1 : 0;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType)
        {
            final boolean folded = viewType == 1;
            final LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, folded ? 0 : ROW));
            final TextView day = new TextView(context);
            day.setTag("day");
            day.setAccessibilityHeading(true);
            day.setAccessibilityDelegate(recorder());
            final FrameLayout made = BubbleRows.row(context, ROW);
            final View entry = made.getChildAt(0);
            made.removeView(entry);
            entry.setAccessibilityDelegate(recorder());
            final TextView quote = new TextView(context);
            quote.setTag("quote");
            quote.setClickable(true);
            quote.setFocusable(true);
            quote.setAccessibilityDelegate(recorder());
            row.addView(day);
            row.addView(entry, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                             ViewGroup.LayoutParams.WRAP_CONTENT));
            row.addView(quote);
            // A folded row as ChatCaptionHelper.collapse_row leaves it: no height, gone.
            row.setVisibility(folded ? View.GONE : View.VISIBLE);
            return new RecyclerView.ViewHolder(row)
            {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder holder, final int position)
        {
            final View row = holder.itemView;
            ((TextView) row.findViewWithTag("day")).setText("Day of " + position);
            AirBubbleRow.of(row).setContentDescription("Message " + position);
            final TextView quote = row.findViewWithTag("quote");
            quote.setText("In reply to a message, " + position);
            final MessageReplyHelper.ReplyMeta meta = new MessageReplyHelper.ReplyMeta();
            quote.setOnClickListener(v -> ReplyReturn.tap(v, meta, m -> ReplyTargetJump.show(list, quoted)));
        }

        @Override
        public int getItemCount()
        {
            return ROWS;
        }
    }
}
