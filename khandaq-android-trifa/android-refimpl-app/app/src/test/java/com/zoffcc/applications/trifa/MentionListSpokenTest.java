package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.res.Resources;
import android.os.Looper;
import android.text.TextUtils;
import android.view.InputDevice;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.platform.app.InstrumentationRegistry;

import com.vanniktech.emoji.EmojiEditText;
import com.vanniktech.emoji.EmojiManager;
import com.vanniktech.emoji.google.GoogleEmojiProvider;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowAccessibilityManager;
import org.robolectric.shadows.ShadowAccessibilityRecord;
import org.robolectric.util.ReflectionHelpers;

import java.lang.reflect.Field;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (GRP-38, docs/SPOKEN.md section 4, WCAG 2.2 4.1.3): the list of members "@" offers in a group's field says
 * how many it offers, "3 members", by its plate, a live region described as those words for a moment (SpokenOnce):
 * once its window has been in sight a moment, as a screen reader hears no change of a window that comes before its
 * first frame is on the screen, and again only as a letter changes that number, once. A letter that keeps the number
 * says nothing, and the list stays in the window it came in. When no member matches, the list goes and nothing is
 * said; a letter taken back brings it, and its number, again. The focus stays in the field, where the person types;
 * while the plate says the number, a touch on a row still reads that row, as with no words; and the list, as it
 * narrows, stands on the field with the rows it offers.
 * <p>
 * What a screen reader hears is read as TalkBack reads the events (heard, docs/SPOKEN.md section 4): a change of a
 * window with no pane says nothing; the title of a pane is said only from the screen's own window or from a window in
 * front with the focus, which the list's window is not; a live region says what it says as TalkBack reads it, a moment
 * after its change. Through the controller of a group's field (GroupMentionInputController) bound as a group's chat
 * binds it, on a field typed letter by letter, TalkBack on, with toxcore the stand-in of GroupJoinExitCostTest. The
 * list's two layouts are built in code (the JVM has no layouts), and each window it comes in is put in sight, as the
 * system puts a window on a device: Robolectric's stays out of sight.
 * <p>
 * On RobolectricTestRunner, which instruments MainActivity for the stand-in, as any class a shadow implements. Not on
 * GroupRelayedHistoryTest.Runner: it leaves out Robolectric's interceptor of the clock, and with it the framework
 * reads 0 from System.nanoTime(), so the Choreographer runs no traversal and no window is laid out.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, shadows = {GroupJoinExitCostTest.Tox.class})
public class MentionListSpokenTest
{
    private static final String PERSON_A = GroupPresenceCostTest.key(11);
    private static final String PERSON_B = GroupPresenceCostTest.key(12);
    private static final String PUPIL_C = GroupPresenceCostTest.key(13);
    private static final List<String> ROWS = Arrays.asList("@personA", "@personB", "@pupilC");

    @Rule
    public final Screens screens = new Screens();

    private final boolean startedBefore = TrifaToxService.is_tox_started;
    private final OrmaDatabase ormaBefore = TrifaToxService.orma;
    private ShadowAccessibilityManager accessibility;
    private GroupMentionInputController mentions;
    private Chat chat;
    /** The row of the field, over which the list stands. */
    private FrameLayout anchor;
    private EmojiEditText field;
    /** How many of the events sent to a screen reader {@link #heard} has read. */
    private int looked;

    @Before
    public void setUp()
    {
        TrifaToxService.orma = new GroupJoinExitCostTest.Counted();
        TrifaToxService.is_tox_started = true;
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x4D);
        GroupJoinExitCostTest.Tox.reset(802L, chatId);
        GroupJoinExitCostTest.Tox.member(1L, PERSON_A, "personA");
        GroupJoinExitCostTest.Tox.member(2L, PERSON_B, "personB");
        GroupJoinExitCostTest.Tox.member(3L, PUPIL_C, "pupilC");
        final String group = HelperGroup.tox_group_by_groupnum__wrapper(GroupJoinExitCostTest.Tox.group);
        final GroupDB g = new GroupDB();
        g.group_identifier = group;
        g.name = "Mentions";
        TrifaToxService.orma.insertIntoGroupDB(g);

        EmojiManager.install(new GoogleEmojiProvider());
        // A finger on the screen's keyboard.
        InstrumentationRegistry.getInstrumentation().setInTouchMode(true);
        final ActivityController<Chat> screen = screens.build(Chat.class).setup();
        chat = screen.get();
        final LinearLayout column = new LinearLayout(chat);
        column.setOrientation(LinearLayout.VERTICAL);
        column.addView(new View(chat), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        // The field in its row, over which the list stands, as the emoji bar of a group's chat.
        anchor = new FrameLayout(chat);
        field = new EmojiEditText(chat);
        anchor.addView(field, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 120));
        column.addView(anchor, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 120));
        chat.setContentView(column);
        screen.windowFocusChanged(true);
        inSight(column);
        // A unit test has none of the app's resources, AppCompat's editTextStyle among them; on a device the field's
        // style lets it take the focus in touch mode.
        field.setFocusableInTouchMode(true);
        assertTrue(field.requestFocus());
        field.setSelection(0);
        mentions = new GroupMentionInputController();
        mentions.bind(chat, field, anchor, () -> group);
        accessibility = shadowOf((AccessibilityManager) chat.getSystemService(Context.ACCESSIBILITY_SERVICE));
        accessibility.setEnabled(true);
        accessibility.setTouchExplorationEnabled(true);
        heard();
    }

    @After
    public void tearDown()
    {
        // As the screen goes (onPause).
        if (mentions != null)
        {
            mentions.dismiss();
        }
        if (accessibility != null)
        {
            accessibility.setTouchExplorationEnabled(false);
            accessibility.setEnabled(false);
        }
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false);
        GroupJoinExitCostTest.Tox.reset(-1L, new byte[32]);
        TrifaToxService.is_tox_started = startedBefore;
        TrifaToxService.orma = ormaBefore;
    }

    @Test
    public void after_at_the_list_says_how_many_members_it_offers_once_its_window_is_in_sight()
    {
        put("@");
        assertTrue("the list comes", popup().isShowing());
        assertEquals("the three members", 3, offered());
        assertEquals("nothing while its window is out of sight", Collections.emptyList(), heard());
        assertNull("the plate tells nothing while its window is out of sight", said());
        inSight(popup().getContentView());
        assertEquals("nothing yet as its window comes into sight", Collections.emptyList(), heard());
        assertNull("the plate tells nothing yet", said());
        moment();
        assertEquals("its number, once its window has been in sight a moment, and nothing else",
                     Collections.singletonList("live: 3 members"), heard());
        assertTrue("the field keeps the focus, where the person types", field.isFocused());
    }

    @Test
    public void a_letter_that_changes_the_number_says_it_once_and_one_that_keeps_it_says_nothing()
    {
        type("@");
        heard();
        final View window = popup().getContentView().getRootView();
        type("p");
        assertEquals("the same three members", 3, offered());
        assertEquals("a letter that keeps the number says nothing", Collections.emptyList(), heard());
        // The plate still says the three as "e" comes: the new number goes out once all the same.
        type("e");
        assertEquals("two members", 2, offered());
        assertEquals("the new number, once", Collections.singletonList("live: 2 members"), heard());
        assertSame("the list stays in the window it came in", window, popup().getContentView().getRootView());
        type("r");
        assertEquals("a letter that keeps the number says nothing again", Collections.emptyList(), heard());
        type("sonA");
        assertEquals("one member", 1, offered());
        assertEquals(Collections.singletonList("live: 1 member"), heard());
        assertTrue("the field keeps the focus", field.isFocused());
    }

    @Test
    public void the_list_that_goes_and_comes_back_says_its_number_again()
    {
        type("@pe");
        heard();
        type("q");
        assertFalse("no member matches: the list goes", popup().isShowing());
        assertEquals("nothing is said as it goes", Collections.emptyList(), heard());
        takeBack();
        assertTrue("the letter taken back brings the list back", popup().isShowing());
        assertEquals("said again as it comes", Collections.singletonList("live: 2 members"), heard());
    }

    @Test
    public void the_list_stands_on_the_field_and_its_rows_follow_what_it_offers()
    {
        type("@");
        assertEquals(ROWS, shown());
        assertOnTheField();
        type("pe");
        assertEquals(Arrays.asList("@personA", "@personB"), shown());
        assertOnTheField();
        type("rsonb");
        assertEquals(Collections.singletonList("@personB"), shown());
        assertOnTheField();
        takeBack();
        assertEquals(Arrays.asList("@personA", "@personB"), shown());
        assertOnTheField();
    }

    @Test
    public void while_the_plate_says_the_number_a_touch_on_each_row_reads_that_row()
    {
        type("@");
        assertEquals("the plate says the number", "3 members", said());
        assertEquals("a touch on each row reads that row while the plate says the number", ROWS, touched());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(SpokenOnce.SAYING_MS));
        assertNull("the words are over", said());
        assertEquals("and so once they are over", ROWS, touched());
    }

    /** Letters typed at the cursor, as the keyboard puts them in, and what they bring on the screen. */
    private void type(final String letters)
    {
        put(letters);
        settle();
    }

    /** Letters typed at the cursor and the main thread run: the window of a list that comes is left out of sight. */
    private void put(final String letters)
    {
        final int at = field.getSelectionStart();
        field.getText().insert(at, letters);
        assertEquals(at + letters.length(), field.getSelectionStart());
        idle();
    }

    /** The letter before the cursor taken back, and what that brings on the screen. */
    private void takeBack()
    {
        final int at = field.getSelectionStart();
        field.getText().delete(at - 1, at);
        assertEquals(at - 1, field.getSelectionStart());
        idle();
        settle();
    }

    /** A window of the list that came put in sight, as the system puts one on a device, and a moment after. */
    private void settle()
    {
        final PopupWindow popup = popup();
        if (popup.isShowing())
        {
            inSight(popup.getContentView());
        }
        moment();
    }

    /** The window of {@code view} in sight, the main thread run after. */
    private static void inSight(final View view)
    {
        if (view.getWindowVisibility() != View.VISIBLE)
        {
            ReflectionHelpers.callInstanceMethod(view.getRootView().getParent(), "dispatchAppVisibility",
                                                 ReflectionHelpers.ClassParameter.from(boolean.class, true));
            idle();
        }
        assertEquals("the window in sight", View.VISIBLE, view.getWindowVisibility());
    }

    private static void idle()
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200));
    }

    /** A second of the screen: a list that came says its number within it, and still says it at its end. */
    private static void moment()
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
    }

    private PopupWindow popup()
    {
        return (PopupWindow) kept("popupWindow");
    }

    /** The words the list's plate says now, a live region described as them; null while it is no live region. */
    private String said()
    {
        final View plate = popup().getContentView();
        if (plate.getAccessibilityLiveRegion() == View.ACCESSIBILITY_LIVE_REGION_NONE)
        {
            return null;
        }
        final CharSequence words = plate.getContentDescription();
        return (words == null) ? "" : words.toString();
    }

    /** How many members the list offers. */
    private int offered()
    {
        return ((RecyclerView.Adapter<?>) kept("adapter")).getItemCount();
    }

    /**
     * The list's window stands on the field's row, its bottom on the row's top, as tall as the list measured as
     * showPopup measures it: as wide as the row, at most four rows and a half.
     */
    private void assertOnTheField()
    {
        final View content = popup().getContentView();
        final int most = chat.getResources().getDimensionPixelSize(R.dimen.group_mention_row_height) * 9 / 2;
        content.measure(View.MeasureSpec.makeMeasureSpec(anchor.getWidth(), View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(most, View.MeasureSpec.AT_MOST));
        final int[] row = new int[2];
        anchor.getLocationInWindow(row);
        final WindowManager.LayoutParams window =
                (WindowManager.LayoutParams) content.getRootView().getLayoutParams();
        assertEquals("the bottom of the list of " + offered() + " on the top of the field's row", row[1],
                     window.y + content.getMeasuredHeight());
    }

    /** The handles the rows of the list show in its window, top to bottom. */
    private List<String> shown()
    {
        final RecyclerView list = popup().getContentView().findViewById(R.id.group_mention_list);
        final List<String> handles = new ArrayList<>();
        for (int i = 0; i < list.getChildCount(); i++)
        {
            handles.add(((TextView) list.getChildAt(i).findViewById(R.id.group_mention_handle)).getText().toString());
        }
        return handles;
    }

    /**
     * What TalkBack's focus takes at a touch on the middle of each row of the list, top to bottom (reads): the system
     * sends a touch of TalkBack's to the list's window as hover events, and the view under the finger tells of it.
     */
    private List<String> touched()
    {
        final View content = popup().getContentView();
        final View window = content.getRootView();
        final RecyclerView list = content.findViewById(R.id.group_mention_list);
        final List<String> read = new ArrayList<>();
        for (int i = 0; i < list.getChildCount(); i++)
        {
            final View row = list.getChildAt(i);
            final int[] at = new int[2];
            row.getLocationInWindow(at);
            final float x = at[0] + (row.getWidth() / 2f);
            final float y = at[1] + (row.getHeight() / 2f);
            final int from = accessibility.getSentAccessibilityEvents().size();
            hover(window, MotionEvent.ACTION_HOVER_ENTER, x, y);
            hover(window, MotionEvent.ACTION_HOVER_EXIT, x, y);
            read.add(reads(from));
        }
        return read;
    }

    private static void hover(final View window, final int action, final float x, final float y)
    {
        final MotionEvent event = MotionEvent.obtain(0L, 0L, action, x, y, 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        window.dispatchGenericMotionEvent(event);
        event.recycle();
    }

    /**
     * What TalkBack's focus takes at the first touch told since event {@code from}: from the view that told of it up,
     * the first that is a stop of its own (stop); a row of the list by its handle.
     */
    private String reads(final int from)
    {
        final List<AccessibilityEvent> sent = accessibility.getSentAccessibilityEvents();
        for (int i = from; i < sent.size(); i++)
        {
            if (sent.get(i).getEventType() != AccessibilityEvent.TYPE_VIEW_HOVER_ENTER)
            {
                continue;
            }
            for (View view = source(sent.get(i)); view != null; view = parent(view))
            {
                if (stop(view))
                {
                    return (view.getParent() instanceof RecyclerView)
                           ? ((TextView) view.findViewById(R.id.group_mention_handle)).getText().toString()
                           : "no row but " + view.getContentDescription();
                }
            }
            return "no stop";
        }
        return "no touch told";
    }

    /**
     * Whether TalkBack takes {@code view} as a stop of its own, as its focus does at a touch: shown, seen by a screen
     * reader and with something to say, its description or its text; pressed, or with no stop around it.
     */
    private static boolean stop(final View view)
    {
        if (!view.isShown() || !view.isImportantForAccessibility())
        {
            return false;
        }
        final boolean says = !TextUtils.isEmpty(view.getContentDescription())
                             || ((view instanceof TextView) && !TextUtils.isEmpty(((TextView) view).getText()));
        if (!says)
        {
            return false;
        }
        if (view.isClickable() || view.isLongClickable())
        {
            return true;
        }
        for (View up = parent(view); up != null; up = parent(up))
        {
            if (stop(up))
            {
                return false;
            }
        }
        return true;
    }

    private static View parent(final View view)
    {
        return (view.getParent() instanceof View) ? (View) view.getParent() : null;
    }

    /** The view an event came from. */
    private static View source(final AccessibilityEvent event)
    {
        return ((ShadowAccessibilityRecord) Shadow.extract(event)).getSourceRoot();
    }

    /** A field of the controller, as bind made it. */
    private Object kept(final String name)
    {
        try
        {
            final Field declared = GroupMentionInputController.class.getDeclaredField(name);
            declared.setAccessible(true);
            return declared.get(mentions);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError(name, e);
        }
    }

    /**
     * What TalkBack says of the events sent to a screen reader since the last look (docs/SPOKEN.md section 4): a pane
     * that comes, "appeared: " and its title, or a new title, "title: ", only from the screen's own window or from a
     * window in front with the focus (titled); a change of a window with no pane, or of a pane that goes, nothing; a
     * change of a live region, "live: " and what the region says as TalkBack reads it, a moment after the change
     * (live); an announcement, "announced: "; a move of its focus, "focus: ".
     */
    private List<String> heard()
    {
        final List<AccessibilityEvent> sent = accessibility.getSentAccessibilityEvents();
        final List<String> heard = new ArrayList<>();
        for (int i = looked; i < sent.size(); i++)
        {
            final AccessibilityEvent event = sent.get(i);
            final String words = TextUtils.join(" ", event.getText());
            if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
            {
                final int change = event.getContentChangeTypes();
                if (!titled(source(event)))
                {
                    continue;
                }
                if ((change & AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_APPEARED) != 0)
                {
                    heard.add("appeared: " + words);
                }
                else if ((change & AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_TITLE) != 0)
                {
                    heard.add("title: " + words);
                }
            }
            else if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
            {
                final String says = live(source(event));
                if (says != null)
                {
                    heard.add("live: " + says);
                }
            }
            else if (event.getEventType() == AccessibilityEvent.TYPE_ANNOUNCEMENT)
            {
                heard.add("announced: " + words);
            }
            else if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
            {
                heard.add("focus: " + words);
            }
        }
        looked = sent.size();
        return heard;
    }

    /**
     * Whether TalkBack says the titles of the panes of {@code view}'s window: the screen's own window, or a window in
     * front with the focus. A window over the screen without the focus, as the list's, it names by them and no more.
     */
    private static boolean titled(final View view)
    {
        if ((view == null) || !(view.getRootView().getLayoutParams() instanceof WindowManager.LayoutParams))
        {
            return false;
        }
        final WindowManager.LayoutParams window = (WindowManager.LayoutParams) view.getRootView().getLayoutParams();
        final boolean screens = (window.type >= WindowManager.LayoutParams.FIRST_APPLICATION_WINDOW)
                                && (window.type <= WindowManager.LayoutParams.LAST_APPLICATION_WINDOW);
        final boolean inFront = view.hasWindowFocus()
                                && ((window.flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) == 0);
        return screens || inFront;
    }

    /**
     * What a live region says as TalkBack reads it, a moment after its change, from the view as it is then: its
     * description, else its text; null when the view is no live region by then, its window is out of sight or it has
     * nothing to say.
     */
    private static String live(final View view)
    {
        if ((view == null) || (view.getAccessibilityLiveRegion() == View.ACCESSIBILITY_LIVE_REGION_NONE)
            || !view.isAttachedToWindow() || (view.getWindowVisibility() != View.VISIBLE) || !view.isShown())
        {
            return null;
        }
        final CharSequence words = !TextUtils.isEmpty(view.getContentDescription()) ? view.getContentDescription()
                                   : (view instanceof TextView) ? ((TextView) view).getText() : null;
        return TextUtils.isEmpty(words) ? null : words.toString();
    }

    /**
     * A group's chat with the app's words, its plurals in English and the tokens of its looks
     * (AirReactionFacesTest.appContext), and the list's two layouts built in code.
     */
    public static class Chat extends Activity
    {
        private Resources ours = null;
        private LayoutInflater layouts = null;

        @Override
        public Resources getResources()
        {
            if (getBaseContext() == null)
            {
                return super.getResources();
            }
            if (ours == null)
            {
                ours = AirReactionFacesTest.appContext().getResources();
            }
            return ours;
        }

        @Override
        public Object getSystemService(final String name)
        {
            if (!Context.LAYOUT_INFLATER_SERVICE.equals(name) || getBaseContext() == null)
            {
                return super.getSystemService(name);
            }
            if (layouts == null)
            {
                layouts = new Layouts((LayoutInflater) super.getSystemService(name), this);
            }
            return layouts;
        }
    }

    /** The list of "@" (group_mention_picker) and its row (group_mention_picker_row); any other layout as before. */
    private static final class Layouts extends LayoutInflater
    {
        private final LayoutInflater screen;

        Layouts(final LayoutInflater screen, final Context context)
        {
            super(screen, context);
            this.screen = screen;
        }

        @Override
        public LayoutInflater cloneInContext(final Context newContext)
        {
            return new Layouts(screen.cloneInContext(newContext), newContext);
        }

        @Override
        public View inflate(final int resource, final ViewGroup root, final boolean attachToRoot)
        {
            final Context context = getContext();
            if (resource == R.layout.group_mention_picker)
            {
                final FrameLayout plate = new FrameLayout(context);
                final RecyclerView list = new RecyclerView(context);
                list.setId(R.id.group_mention_list);
                plate.addView(list, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                 ViewGroup.LayoutParams.WRAP_CONTENT));
                return plate;
            }
            if (resource == R.layout.group_mention_picker_row)
            {
                final LinearLayout row = new LinearLayout(context);
                row.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 64));
                final AirTileView tile = new AirTileView(context);
                tile.setId(R.id.group_mention_tile);
                row.addView(tile, new LinearLayout.LayoutParams(44, 44));
                for (final int id : new int[]{R.id.group_mention_name, R.id.group_mention_handle})
                {
                    final TextView text = new TextView(context);
                    text.setId(id);
                    row.addView(text);
                }
                return row;
            }
            return screen.inflate(resource, root, attachToRoot);
        }
    }
}
