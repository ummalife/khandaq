package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.content.res.XmlResourceParser;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (21.12.2026, main): the menu of a message in a room too short for all of its rows (a small phone, a phone on
 * its side, large text) stays in the room, and its last item and the lines under it are reached: the rows scroll in the
 * card, the reactions stay over it. They ran out of the card, the last ones with no height at all.
 * <p>
 * The menu is the real one (AirMessagePopup) with the longest list a text has: ours, with a link, delivered, that
 * deletes itself. The unit tests have none of the app's resources: a dimension is its token at 1dp to 1px
 * (BubbleTokens), a word is the name of its string.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AirMenuRoomTest
{
    private static final String SMALL = "w320dp-h480dp-port-mdpi";
    private static final String SMALL_ON_ITS_SIDE = "w480dp-h320dp-land-mdpi";
    private static final String ON_ITS_SIDE = "w891dp-h411dp-land-mdpi";
    private static final String PHONE = "w411dp-h891dp-port-mdpi";
    private static final String NARROWER = "w393dp-h851dp-port-mdpi";
    private static final String NARROWER_ON_ITS_SIDE = "w851dp-h393dp-land-mdpi";
    /** The gap the menu keeps from the ends of the room and from its message (kq_space_8). */
    private static final int GAP = 8;
    /** What the menu keeps from the sides of the screen (kq_space_16). */
    private static final int SIDE = 16;
    /** The least height of a row (kq_size_menu_row). */
    private static final int ROW = 54;
    private static final int MESSAGE = 60;
    /** The id of the message held down. */
    private static final long HELD = 7L;
    /** The line of a day and the gap above the first message of a run. */
    private static final int DAY = 31;
    private static final int RUN = 12;

    @Rule
    public final Screens screens = new Screens();

    private Chat chat;
    private View message;
    private AirMessagePopup menu;

    @After
    public void tearDown()
    {
        if (menu != null)
        {
            call("dismissNow");
        }
    }

    @Test
    public void in_a_room_too_short_for_it_the_menu_stays_in_it_and_every_item_takes_a_tap()
    {
        for (final String room : new String[]{SMALL, SMALL_ON_ITS_SIDE, ON_ITS_SIDE})
        {
            open(room, 0);
            final Rect column = at(view("column"));
            final int bottom = view("root").getHeight() - GAP;
            assertTrue(room + ": the menu at " + column, column.top >= GAP && column.bottom <= bottom);
            final Rect reactions = at(view("reactionsShown"));
            final Rect card = at(view("cardShown"));
            assertEquals(room + ": the reactions whole", 56, reactions.height());
            assertEquals(room + ": over the card", reactions.bottom + GAP, card.top);

            for (final View row : rows())
            {
                final String what = room + ": " + row.getContentDescription();
                // As TalkBack and the focus of a keyboard bring a row into sight.
                row.requestRectangleOnScreen(new Rect(0, 0, row.getWidth(), row.getHeight()), true);
                frames(2);
                final Rect at = at(row);
                assertTrue(what + " is " + at.height() + " high", at.height() >= ROW);
                assertTrue(what + " at " + at + " in the card at " + at(view("cardShown")),
                           at(view("cardShown")).contains(at));
                final int[] taps = {0};
                row.setOnClickListener(v -> taps[0]++);
                touch(at.centerX(), at.centerY(), at.centerX(), at.centerY());
                assertEquals(what + " takes its tap", 1, taps[0]);
            }
            assertShown(room);
            call("dismissNow");
            menu = null;
        }
    }

    @Test
    public void a_drag_on_the_card_scrolls_its_rows_and_neither_picks_one_nor_closes_the_menu()
    {
        open(SMALL, 0);
        final List<View> rows = rows();
        final int[] taps = {0};
        for (final View row : rows)
        {
            row.setOnClickListener(v -> taps[0]++);
        }
        final Rect card = at(view("cardShown"));
        final int first = at(rows.get(0)).top;
        touch(card.centerX(), card.top + 3 * ROW, card.centerX(), card.top + ROW);
        assertTrue("the rows went up with the finger", at(rows.get(0)).top < first);

        // To the end and past it: the line of the time left, the last of the card, stands at its foot.
        for (int i = 0; i < 6; i++)
        {
            touch(card.centerX(), card.bottom - 10, card.centerX(), card.top + 10);
        }
        assertEquals(card, at(view("cardShown")));
        final Rect last = at(lastOf(view("cardShown")));
        assertEquals("the end of the rows at the foot of the card", card.bottom, last.bottom);
        assertTrue(last.height() > 0);
        // And back to the first.
        for (int i = 0; i < 6; i++)
        {
            touch(card.centerX(), card.top + 10, card.centerX(), card.bottom - 10);
        }
        assertEquals(first, at(rows.get(0)).top);
        assertEquals("no drag picked an item", 0, taps[0]);
        assertShown("a drag");
    }

    @Test
    public void a_card_that_holds_every_row_does_not_scroll_and_stands_by_its_message_as_before()
    {
        open(PHONE, 0);
        final Rect said = at(message);
        assertEquals("under its message", said.bottom + GAP, at(view("column")).top);
        final Rect card = at(view("cardShown"));
        for (final View row : rows())
        {
            assertEquals(ROW, row.getHeight());
            assertTrue(card.contains(at(row)));
        }
        assertEquals(card.bottom, at(lastOf(view("cardShown"))).bottom);
        final int first = at(rows().get(0)).top;
        touch(card.centerX(), card.top + 3 * ROW, card.centerX(), card.top + ROW);
        assertEquals("nothing to scroll", first, at(rows().get(0)).top);
        final AccessibilityNodeInfo node = view("cardShown").createAccessibilityNodeInfo();
        assertFalse(node.isScrollable());
        assertShown("a drag on a card that holds all");
        assertEquals("laid out once", 0, ((FrameLayout.LayoutParams) view("column").getLayoutParams()).bottomMargin);
    }

    /** What TalkBack goes by: the card says that it scrolls, does, and the lines under the items are stops of their own. */
    @Test
    public void talkback_scrolls_the_card_to_its_last_item_and_to_the_lines_under_it()
    {
        open(SMALL_ON_ITS_SIDE, 0);
        final View card = view("cardShown");
        assertTrue(card.createAccessibilityNodeInfo().isScrollable());
        for (int i = 0; i < 20 && card.canScrollVertically(1); i++)
        {
            assertTrue(card.performAccessibilityAction(
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.getId(), null));
            for (int frame = 0; frame < 40; frame++)
            {
                frames(1);
                // Drawing takes the scroll on, and nothing draws here.
                card.computeScroll();
            }
        }
        final List<View> rows = rows();
        final View select = rows.get(rows.size() - 1);
        assertTrue("Select at " + at(select) + " in the card at " + at(card), at(card).contains(at(select)));
        final ViewGroup all = (ViewGroup) select.getParent();
        final int items = all.indexOfChild(select);
        int lines = 0;
        for (int i = items + 1; i < all.getChildCount(); i++)
        {
            final View line = all.getChildAt(i);
            if (line instanceof ViewGroup)
            {
                lines++;
                assertTrue("the line " + lines + " is a stop", line.isScreenReaderFocusable());
                assertTrue(at(card).contains(at(line)));
            }
        }
        assertEquals("the line of delivery and the line of the time left", 2, lines);
    }

    /** The full list of reactions, which takes the place of the menu, is lower in such a room as well. */
    @Test
    public void the_full_list_of_reactions_is_as_high_as_the_room_at_most()
    {
        final View plate = AirReactionList.plate(screens.build(Activity.class).setup().get(), 293);
        final int[][] rooms = {{395, 293}, {293, 293}, {264, 264}};
        for (final int[] room : rooms)
        {
            plate.measure(View.MeasureSpec.makeMeasureSpec(379, View.MeasureSpec.EXACTLY),
                          View.MeasureSpec.makeMeasureSpec(room[0], View.MeasureSpec.AT_MOST));
            assertEquals("in " + room[0], room[1], plate.getMeasuredHeight());
        }
        // As wide as the card, by the room there is as it is measured.
        for (final int[] wide : new int[][]{{361, 361}, {819, 400}})
        {
            plate.measure(View.MeasureSpec.makeMeasureSpec(wide[0], View.MeasureSpec.AT_MOST),
                          View.MeasureSpec.makeMeasureSpec(395, View.MeasureSpec.AT_MOST));
            assertEquals("in a room " + wide[0] + " wide", wide[1], plate.getMeasuredWidth());
        }
        final String popup = ChatPinsTest.read("src/main/java/com/zoffcc/applications/trifa/AirMessagePopup.java");
        ChatPinsTest.assertInOrder(
                ChatPinsTest.bare(ChatPinsTest.body(popup, "private void placeFullList()")),
                "if(keepInRoom()){root.post(this::placeFullList);return;}", "column.setTranslationY(columnTop());");
    }

    /** The phone turned on its side with the menu open: the menu is placed again, in the room there is now, and back. */
    @Test
    public void a_menu_open_while_the_phone_is_turned_keeps_to_the_room_there_is_now()
    {
        open(PHONE, 0);
        final Rect upright = at(view("column"));

        turn(891, 411);
        final Rect column = at(view("column"));
        assertEquals("from the top of the room", GAP, column.top);
        assertEquals("to its foot", 411 - GAP, column.bottom);
        final Rect card = at(view("cardShown"));
        final View select = rows().get(9);
        select.requestRectangleOnScreen(new Rect(0, 0, select.getWidth(), select.getHeight()), true);
        frames(2);
        assertTrue(card.contains(at(select)));
        assertShown("a turn");

        turn(411, 891);
        assertEquals("whole again, by its message", upright, at(view("column")));
        assertFalse(view("cardShown").canScrollVertically(1));
    }

    /**
     * The menu's window and the screen under it get their new sizes one after the other: once the screen has its own,
     * the message stands elsewhere, and the menu goes by it. A menu that went leaves nothing on the screen.
     */
    @Test
    public void the_menu_goes_by_its_message_once_the_screen_under_it_has_its_new_size()
    {
        open(PHONE, 0);
        final int before = at(message).bottom;
        assertEquals(before + GAP, at(view("column")).top);
        ((FrameLayout.LayoutParams) message.getLayoutParams()).topMargin = 20;
        resize(chat.getWindow().getDecorView(), 411, 880);
        assertEquals(before + 20, at(message).bottom);
        assertEquals("under its message", before + 20 + GAP, at(view("column")).top);
        assertShown("the screen's new size");
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(
                ChatPinsTest.read("src/main/java/com/zoffcc/applications/trifa/AirMessagePopup.java"),
                "private void onDismissed()")).contains("decor.removeOnLayoutChangeListener(resized);"));
    }

    /** As wide as the room up to the 400 of the full list of reactions; past that at the side of its message. */
    @Test
    public void the_card_is_as_wide_as_the_room_up_to_400_and_then_at_the_side_of_its_message()
    {
        for (final boolean ours : new boolean[]{true, false})
        {
            open(NARROWER, 0, ours);
            Rect card = at(view("cardShown"));
            assertEquals(SIDE, card.left);
            assertEquals(393 - SIDE, card.right);
            call("dismissNow");

            open(NARROWER_ON_ITS_SIDE, 0, ours);
            card = at(view("cardShown"));
            assertEquals(400, card.width());
            assertEquals(ours ? "ours, at the end" : "theirs, at the start",
                         ours ? 851 - SIDE - 400 : SIDE, card.left);
            call("dismissNow");
            menu = null;
        }
    }

    /** Opened on its side, then turned upright: the reactions and the card no wider than the room there is now. */
    @Test
    public void a_menu_opened_on_a_phone_on_its_side_is_no_wider_than_the_phone_turned_upright()
    {
        open(NARROWER_ON_ITS_SIDE, 0);
        assertEquals(8 * 48 + 2 * 4, at(view("reactionsShown")).width());

        turn(393, 851);
        for (final String part : new String[]{"reactionsShown", "cardShown"})
        {
            final Rect at = at(view(part));
            assertEquals(part, SIDE, at.left);
            assertEquals(part, 393 - SIDE, at.right);
        }

        turn(851, 393);
        assertEquals(8 * 48 + 2 * 4, at(view("reactionsShown")).width());
        assertEquals(400, at(view("cardShown")).width());
        assertShown("two turns");
    }

    /**
     * The first message of a day: the line of the day over it and the gap above it are its row's. Wherever in the row
     * the finger was, the menu stands by the bubble, and there again once the phone was turned and turned back: it took
     * its place from the view held down as it opened and from the whole row after a turn, 31dp higher.
     */
    @Test
    public void the_menu_stands_by_the_message_and_not_by_its_row_as_it_opens_and_after_a_turn()
    {
        final String[] held = {"held by its words", "held by the row of its bubble", "held beside its bubble"};
        for (int part = 0; part < held.length; part++)
        {
            RuntimeEnvironment.setQualifiers(PHONE);
            chat = screens.build(Chat.class).setup().get();
            final RecyclerView log = new RecyclerView(chat);
            final LinearLayoutManager newest = new LinearLayoutManager(chat);
            newest.setStackFromEnd(true);
            log.setLayoutManager(newest);
            log.setAdapter(new FirstOfADay(chat));
            chat.setContentView(log);
            frames(5);
            final View row = log.getChildAt(0);
            final AirBubbleLayout bubble = AirMenuHighlightUi.shape(row);
            assertEquals("the line of the day and the gap", DAY + RUN, at(bubble).top - at(row).top);

            menuOf(new View[]{bubble.getChildAt(0), AirBubbleRow.of(row), row}[part], true);
            assertEquals(held[part], at(bubble).top - GAP, at(view("column")).bottom);
            final Rect opened = at(view("column"));

            for (final int[] size : new int[][]{{891, 411}, {411, 891}})
            {
                resize(chat.getWindow().getDecorView(), size[0], size[1]);
                turn(size[0], size[1]);
            }
            assertEquals(held[part] + ", turned and turned back", opened, at(view("column")));
            assertShown(held[part]);
            call("dismissNow");
            menu = null;
        }
    }

    /** A chat of one message, the first of its day, in a row of the chats: the line of the day, the gap, the bubble. */
    private static final class FirstOfADay extends MessagelistAdapter
    {
        private final Context context;

        FirstOfADay(final Context context)
        {
            super(context, new ArrayList<>(Collections.singletonList(message(HELD))));
            this.context = context;
        }

        private static Message message(final long id)
        {
            final Message m = new Message();
            m.id = id;
            return m;
        }

        @Override
        public int getItemViewType(final int position)
        {
            return 0;
        }

        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(final ViewGroup parent, final int viewType)
        {
            final LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                              ViewGroup.LayoutParams.WRAP_CONTENT));
            row.addView(new View(context), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, DAY));
            final View entry = BubbleRows.row(context, ViewGroup.LayoutParams.WRAP_CONTENT);
            AirBubbleRow.of(entry).setGapAbove(RUN);
            row.addView(entry);
            return new RecyclerView.ViewHolder(row)
            {
            };
        }

        @Override
        public void onBindViewHolder(final RecyclerView.ViewHolder holder, final int position)
        {
            menu_highlight.bound(holder, position);
        }

        @Override
        public void onBindViewHolder(final RecyclerView.ViewHolder holder, final int position, final List payloads)
        {
            onBindViewHolder(holder, position);
        }
    }

    /** The window of the menu in its new size, as the system gives it when the phone is turned. */
    private void turn(final int width, final int height)
    {
        resize(view("root").getRootView(), width, height);
        assertEquals(width, view("root").getWidth());
        assertEquals(height, view("root").getHeight());
    }

    private void resize(final View window, final int width, final int height)
    {
        final WindowManager.LayoutParams size = (WindowManager.LayoutParams) window.getLayoutParams();
        size.width = width;
        size.height = height;
        chat.getWindowManager().updateViewLayout(window, size);
        frames(5);
    }

    // ---- the menu ----

    private void open(final String room, final int messageTop)
    {
        open(room, messageTop, true);
    }

    private void open(final String room, final int messageTop, final boolean ours)
    {
        RuntimeEnvironment.setQualifiers(room);
        chat = screens.build(Chat.class).setup().get();
        final FrameLayout log = new FrameLayout(chat);
        message = new View(chat);
        final FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                             MESSAGE, Gravity.TOP);
        params.topMargin = messageTop;
        log.addView(message, params);
        chat.setContentView(log);
        frames(5);
        menuOf(message, ours);
        assertEquals(room, 1f, view("column").getAlpha(), 0f);
    }

    /** The menu of a message held down at {@code heldAt}. */
    private void menuOf(final View heldAt, final boolean ours)
    {
        try
        {
            final Class<?> heldType = Class.forName(AirMessagePopup.class.getName() + "$Held");
            final Constructor<?> newHeld = heldType.getDeclaredConstructor();
            newHeld.setAccessible(true);
            final Object held = newHeld.newInstance();
            set(held, "id", HELD);
            set(held, "row", heldAt);
            set(held, "atEnd", ours);
            set(held, "canReact", true);
            set(held, "facts", facts());
            set(held, "footer", new AirMessageMenu.Footer(AirMessageMenu.FooterKind.DELIVERED,
                                                          System.currentTimeMillis() - 60_000L));
            set(held, "status", AirConversationModel.EntryStatus.DELIVERED);
            set(held, "autoDeleteEnd", System.currentTimeMillis() + 6L * 24L * 3600_000L);
            final Constructor<AirMessagePopup> newMenu =
                    AirMessagePopup.class.getDeclaredConstructor(Activity.class, heldType);
            newMenu.setAccessible(true);
            menu = newMenu.newInstance(chat, held);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError(e);
        }
        call("show");
        frames(40);
    }

    /** The longest menu of a text: ours, with a link, on a device that translates. */
    private static AirMessageMenu.Facts facts()
    {
        final AirMessageMenu.Facts facts = new AirMessageMenu.Facts();
        facts.own = true;
        facts.isText = true;
        facts.hasText = true;
        facts.hasLink = true;
        facts.canReply = true;
        facts.canEdit = true;
        facts.canPin = true;
        facts.canTranslate = true;
        return facts;
    }

    /** The rows of the items, top to bottom, by their words. */
    private List<View> rows()
    {
        final List<View> rows = new ArrayList<>();
        for (final AirMessageMenu.Item item : AirMessageMenu.items(facts()))
        {
            final View row = find(view("root"), chat.getString(AirMessagePopup.labelOf(item)));
            assertNotNull(item.toString(), row);
            rows.add(row);
        }
        assertEquals(10, rows.size());
        return rows;
    }

    private static View find(final View from, final String words)
    {
        if (words.contentEquals(String.valueOf(from.getContentDescription())))
        {
            return from;
        }
        if (from instanceof ViewGroup)
        {
            for (int i = 0; i < ((ViewGroup) from).getChildCount(); i++)
            {
                final View found = find(((ViewGroup) from).getChildAt(i), words);
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    /** The last row of the card, whatever holds the rows. */
    private static View lastOf(final View card)
    {
        ViewGroup rows = (ViewGroup) card;
        while (rows.getChildCount() == 1)
        {
            rows = (ViewGroup) rows.getChildAt(0);
        }
        return rows.getChildAt(rows.getChildCount() - 1);
    }

    private void assertShown(final String after)
    {
        assertFalse(after + " closed the menu", (Boolean) get(menu, "closing"));
        assertTrue(after, view("root").isAttachedToWindow());
    }

    /** Where {@code view} stands on the screen, whole, whatever hides it. */
    private static Rect at(final View view)
    {
        final int[] at = new int[2];
        view.getLocationOnScreen(at);
        return new Rect(at[0], at[1], at[0] + view.getWidth(), at[1] + view.getHeight());
    }

    /** A finger down on the menu, moved in eight steps and lifted; without a move a tap. */
    private void touch(final int fromX, final int fromY, final int toX, final int toY)
    {
        final View window = view("root").getRootView();
        final long down = SystemClock.uptimeMillis();
        send(window, down, MotionEvent.ACTION_DOWN, fromX, fromY);
        for (int i = 1; i <= 8 && (fromX != toX || fromY != toY); i++)
        {
            frames(1);
            send(window, down, MotionEvent.ACTION_MOVE, fromX + (toX - fromX) * i / 8f, fromY + (toY - fromY) * i / 8f);
        }
        // Held still before it lifts, so nothing flies on.
        frames(12);
        send(window, down, MotionEvent.ACTION_UP, toX, toY);
        frames(30);
    }

    private static void send(final View window, final long down, final int action, final float x, final float y)
    {
        final MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
        window.dispatchTouchEvent(event);
        event.recycle();
    }

    private static void frames(final int count)
    {
        for (int i = 0; i < count; i++)
        {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16));
        }
    }

    private View view(final String field)
    {
        return (View) get(menu, field);
    }

    private void call(final String method)
    {
        try
        {
            final Method called = AirMessagePopup.class.getDeclaredMethod(method);
            called.setAccessible(true);
            called.invoke(menu);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError(method, e);
        }
    }

    private static Object get(final Object of, final String field)
    {
        try
        {
            final Field kept = of.getClass().getDeclaredField(field);
            kept.setAccessible(true);
            return kept.get(of);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError(field, e);
        }
    }

    private static void set(final Object of, final String field, final Object value)
    {
        try
        {
            final Field kept = of.getClass().getDeclaredField(field);
            kept.setAccessible(true);
            kept.set(of, value);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError(field, e);
        }
    }

    /** A conversation's screen with the tokens, the names of the words and grey for a picture of the app. */
    public static class Chat extends Activity
    {
        private Resources ours = null;

        @Override
        public Resources getResources()
        {
            if (getBaseContext() == null)
            {
                return super.getResources();
            }
            if (ours == null)
            {
                final Resources real = super.getResources();
                ours = named(real, BubbleTokens.context(getBaseContext(), 1f, id -> (id >>> 24) == 0x7f
                                                                                    ? new ColorDrawable(Color.GRAY) : null)
                                               .getResources());
            }
            return ours;
        }

        private static Resources named(final Resources real, final Resources tokens)
        {
            return new Resources(real.getAssets(), real.getDisplayMetrics(), real.getConfiguration())
            {
                @Override
                public float getDimension(final int id)
                {
                    return tokens.getDimension(id);
                }

                @Override
                public int getDimensionPixelSize(final int id)
                {
                    return tokens.getDimensionPixelSize(id);
                }

                @Override
                public int getInteger(final int id)
                {
                    return tokens.getInteger(id);
                }

                @Override
                public int getColor(final int id, @Nullable final Theme theme)
                {
                    return tokens.getColor(id, theme);
                }

                @Override
                public Drawable getDrawable(final int id, @Nullable final Theme theme)
                {
                    return tokens.getDrawable(id, theme);
                }

                @Override
                public XmlResourceParser getAnimation(final int id)
                {
                    return tokens.getAnimation(id);
                }

                @Override
                public CharSequence getText(final int id)
                {
                    final String name = BubbleTokens.name(R.string.class, id);
                    return name == null ? super.getText(id) : name;
                }

                @Override
                public CharSequence getQuantityText(final int id, final int quantity)
                {
                    final String name = BubbleTokens.name(R.plurals.class, id);
                    return name == null ? super.getQuantityText(id, quantity) : name;
                }

                @Override
                public Configuration getConfiguration()
                {
                    return tokens.getConfiguration();
                }
            };
        }
    }
}
