package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowAccessibilityManager;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (accessibility A-30, level 2; docs/SPOKEN.md section 4, "Reactions drawn anew"): the row of reactions is
 * drawn anew at every binding of its message, a press of a chip included, and a focus that stood on a chip went with
 * it. Now TalkBack's focus and a keyboard's stay on the chip of the same emoji; where that chip went, on the chip in
 * its place, the next one, else the one before; where the row went, on the message. A focus that stood on no chip (a
 * finger's tap, TalkBack on the message) moves none. A window of Robolectric is not shown, and ViewRootImpl takes
 * TalkBack's focus off such a window at its next traversal: the events tell where it went (AppearanceFocusTest).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ReactionChipFocusTest
{
    /** No group the tests know: its members are named by the label of their key and have no photo. */
    private static final String GROUP = "test-group";
    private static final String OWN = HelperMessageReaction.OWN_MARKER;
    private static final String A = key('A');
    private static final String B = key('B');
    private static final String C = key('C');
    private static final String THUMB = "\uD83D\uDC4D";
    private static final String HEART = "\u2764\uFE0F";
    private static final String FIRE = "\uD83D\uDD25";
    /** The words of the message the row stands under. */
    private static final String MESSAGE = "Salam, see you at six";

    @Rule
    public final Screens screens = new Screens();

    private Context context;
    private AccessibilityManager accessibility;

    @Before
    public void setUp() throws Exception
    {
        context = AirReactionFacesTest.appContext();
        accessibility = ShadowAccessibilityManager.getInstance(ApplicationProvider.getApplicationContext());
    }

    @After
    public void tearDown()
    {
        shadowOf(accessibility).setTouchExplorationEnabled(false);
        shadowOf(accessibility).setEnabled(false);
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false);
    }

    @Test
    public void talkbacks_focus_stays_on_the_chip_of_its_emoji_drawn_anew()
    {
        spoken();
        final ViewGroup itemView = itemView();
        bind(itemView, reactions(entry(THUMB, A, OWN), entry(HEART, B)), null);
        final View before = chip(itemView, 0);
        assertTrue(focus(before));
        final int told = told();

        // A press of the chip took our reaction away, and the row is drawn anew.
        bind(itemView, reactions(entry(THUMB, A), entry(HEART, B)), null);
        idle();

        assertNotSame("a new chip", before, chip(itemView, 0));
        assertEquals("TalkBack's focus on the new chip of the same emoji, and on no other", List.of(THUMB),
                     focusedSince(told));
        assertFalse("it no longer holds ours", chip(itemView, 0).createAccessibilityNodeInfo().isSelected());
    }

    @Test
    public void where_its_chip_went_the_chip_in_its_place_takes_talkbacks_focus_the_next_else_the_one_before()
    {
        spoken();
        final ViewGroup itemView = itemView();
        bind(itemView, reactions(entry(THUMB, OWN), entry(HEART, B), entry(FIRE, C)), null);
        assertTrue(focus(chip(itemView, 0)));
        int told = told();

        // Ours was the chip's only reaction: it goes, and the chip after it stands in its place.
        bind(itemView, reactions(entry(HEART, B), entry(FIRE, C)), null);
        idle();
        assertEquals("the chip after it", List.of(HEART), focusedSince(told));

        // The last chip goes: the one before it.
        bind(itemView, reactions(entry(HEART, B), entry(FIRE, C, OWN)), null);
        idle();
        assertTrue(focus(chip(itemView, 1)));
        told = told();
        bind(itemView, reactions(entry(HEART, B)), null);
        idle();
        assertEquals("the chip before it", List.of(HEART), focusedSince(told));
    }

    @Test
    public void where_the_row_went_the_message_takes_talkbacks_focus()
    {
        spoken();
        final ViewGroup itemView = itemView();
        bind(itemView, reactions(entry(THUMB, OWN)), null);
        assertTrue(focus(chip(itemView, 0)));
        final int told = told();

        bind(itemView, "[]", null);
        idle();

        assertEquals(View.GONE, chipsOf(itemView).getVisibility());
        assertEquals("the message", List.of(MESSAGE), focusedSince(told));
    }

    @Test
    public void a_keyboards_focus_stays_on_the_chip_of_its_emoji_drawn_anew()
    {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false);
        final ViewGroup itemView = itemView();
        bind(itemView, reactions(entry(THUMB, A, OWN), entry(HEART, B)), null);
        idle();
        assertFalse("a keyboard's window", itemView.isInTouchMode());
        final View before = chip(itemView, 1);
        assertTrue(before.requestFocus());

        bind(itemView, reactions(entry(THUMB, A, OWN), entry(HEART, B, OWN)), null);
        idle();

        assertNotSame("a new chip", before, chip(itemView, 1));
        assertTrue("the keyboard's focus on the new chip of the same emoji", chip(itemView, 1).isFocused());
    }

    @Test
    public void talkbacks_focus_stays_on_a_chip_with_faces_drawn_anew()
    {
        spoken();
        final ViewGroup itemView = itemView();
        bind(itemView, reactions(entry(THUMB, A, OWN)), GROUP);
        assertTrue(focus(chip(itemView, 0)));
        final int told = told();

        bind(itemView, reactions(entry(THUMB, A, B)), GROUP);
        idle();

        final List<String> focused = focusedSince(told);
        assertEquals("one focus, on the chip with faces: " + focused, 1, focused.size());
        assertTrue(chip(itemView, 0) instanceof LinearLayout);
        assertEquals(String.valueOf(chip(itemView, 0).getContentDescription()), focused.get(0));
    }

    @Test
    public void a_focus_on_no_chip_moves_none_a_fingers_tap_nor_talkback_on_the_message()
    {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(true);
        final ViewGroup itemView = itemView();
        final List<String> taps = new ArrayList<>();
        ChatReactionsUiHelper.bind_reactions_row(itemView, reactions(entry(THUMB, A, OWN)), null, taps::add);
        idle();
        assertTrue("a finger's window", itemView.isInTouchMode());
        chip(itemView, 0).performClick();
        assertEquals(List.of(THUMB), taps);

        bind(itemView, reactions(entry(THUMB, A)), null);
        idle();
        assertNull("no focus taken", itemView.findFocus());

        // TalkBack's focus on the message itself stays there.
        spoken();
        final View message = itemView.findViewById(R.id.layout_message_container);
        assertTrue(focus(message));
        final int told = told();
        bind(itemView, reactions(entry(THUMB, A, OWN)), null);
        idle();
        assertEquals(List.of(), focusedSince(told));
    }

    // ---- helpers ----

    /**
     * A message on a screen of its own, closed after the test (Screens): its row (layout_message_container) holds
     * its words and the row of reactions, and its long press opens its menu, as the holders give it.
     */
    private ViewGroup itemView()
    {
        final ActivityController<Activity> controller = screens.build(Activity.class).setup();
        final FrameLayout itemView = new FrameLayout(context);
        final LinearLayout message = new LinearLayout(context);
        message.setId(R.id.layout_message_container);
        message.setOrientation(LinearLayout.VERTICAL);
        message.setContentDescription(MESSAGE);
        message.setOnLongClickListener(v -> true);
        final AirReactionsLayout chips = new AirReactionsLayout(context);
        chips.setId(R.id.reactions_row);
        message.addView(chips);
        itemView.addView(message);
        controller.get().setContentView(itemView);
        controller.windowFocusChanged(true);
        idle();
        return itemView;
    }

    private static void bind(final View itemView, final String reactions, final String groupId)
    {
        ChatReactionsUiHelper.bind_reactions_row(itemView, reactions, groupId, emoji -> { });
    }

    private static ViewGroup chipsOf(final View itemView)
    {
        return itemView.findViewById(R.id.reactions_row);
    }

    private static View chip(final View itemView, final int index)
    {
        return chipsOf(itemView).getChildAt(index);
    }

    private static boolean focus(final View view)
    {
        return view.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
    }

    /** TalkBack on: the screen reader of touch exploration. */
    private void spoken()
    {
        shadowOf(accessibility).setEnabled(true);
        shadowOf(accessibility).setTouchExplorationEnabled(true);
    }

    /** How many events the views told TalkBack so far. */
    private int told()
    {
        return shadowOf(accessibility).getSentAccessibilityEvents().size();
    }

    /**
     * What each view TalkBack's focus was given to after the first {@code before} events says: its description, else
     * its text.
     */
    private List<String> focusedSince(final int before)
    {
        final List<AccessibilityEvent> events = shadowOf(accessibility).getSentAccessibilityEvents();
        final List<String> focused = new ArrayList<>();
        for (int i = before; i < events.size(); i++)
        {
            final AccessibilityEvent event = events.get(i);
            if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
            {
                final CharSequence description = event.getContentDescription();
                final List<CharSequence> text = event.getText();
                focused.add(description != null ? description.toString()
                                                : text.isEmpty() ? "" : text.get(0).toString());
            }
        }
        return focused;
    }

    private static void idle()
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100L));
    }

    private static String key(final char letter)
    {
        final StringBuilder key = new StringBuilder();
        for (int i = 0; i < 64; i++)
        {
            key.append(i < 6 ? letter : '0');
        }
        return key.toString();
    }

    private static String reactions(final String... entries)
    {
        return "[" + String.join(",", entries) + "]";
    }

    private static String entry(final String emoji, final String... actors)
    {
        final List<String> quoted = new ArrayList<>();
        for (final String actor : actors)
        {
            quoted.add("\"" + actor + "\"");
        }
        return "{\"e\":\"" + emoji + "\",\"p\":[" + String.join(",", quoted) + "]}";
    }
}
