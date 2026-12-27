package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (accessibility A-30, WCAG 4.1.2, 1.4.1): a chip of the reactions under a message is a button that says
 * whether it holds our reaction, selected when it does, as the bar over a message says ours (AirReactionBar): its
 * ground alone said so, and TalkBack could not tell whether a double tap would put the reaction or take it away. A
 * chip with faces keeps its words, and a long press keeps its own: Who reacted in a group, the menu of the message
 * in a person's chat. A chip with no tap is no button, yet still says ours. The row stands on a screen, for a view
 * says its words and its state to TalkBack only once it is on a window.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ReactionChipSpokenTest
{
    /** No group the tests know: its members are named by the label of their key and have no photo. */
    private static final String GROUP = "test-group";
    private static final String OWN = HelperMessageReaction.OWN_MARKER;
    private static final String A = key('A');
    private static final String B = key('B');
    private static final String C = key('C');
    private static final String D = key('D');
    private static final String THUMB = "\uD83D\uDC4D";
    private static final String HEART = "\u2764\uFE0F";
    private static final String BUTTON = Button.class.getName();
    private static final String OURS_NOT_SELECTED = "the chip that holds our reaction is not selected";
    private static final String THEIRS_SELECTED = "a chip of theirs alone is selected";

    @Rule
    public final Screens screens = new Screens();

    private Context context;

    @Before
    public void setUp()
    {
        context = AirReactionFacesTest.appContext();
    }

    @Test
    public void in_a_persons_chat_each_chip_is_a_button_and_the_one_that_holds_ours_is_selected()
    {
        final ViewGroup itemView = itemView();
        final List<String> tapped = new ArrayList<>();
        ChatReactionsUiHelper.bind_reactions_row(itemView, reactions(entry(THUMB, A, OWN), entry(HEART, A)),
                                                 tapped::add);
        settle();
        final ViewGroup chips = chipsOf(itemView);
        assertEquals(2, chips.getChildCount());
        final TextView ours = (TextView) chips.getChildAt(0);
        final TextView theirs = (TextView) chips.getChildAt(1);

        final AccessibilityNodeInfo oursSaid = said(ours);
        assertEquals(BUTTON, String.valueOf(oursSaid.getClassName()));
        assertTrue(OURS_NOT_SELECTED, oursSaid.isSelected());
        assertFalse(oursSaid.isCheckable());
        assertEquals(THUMB + " 2", String.valueOf(oursSaid.getText()));

        final AccessibilityNodeInfo theirsSaid = said(theirs);
        assertEquals(BUTTON, String.valueOf(theirsSaid.getClassName()));
        assertFalse(THEIRS_SELECTED, theirsSaid.isSelected());
        assertEquals(HEART, String.valueOf(theirsSaid.getText()));

        // A tap still toggles the reaction, and the long press stays the message's: no label of its own.
        ours.performClick();
        theirs.performClick();
        assertEquals(Arrays.asList(THUMB, HEART), tapped);
        assertTrue(ours.isLongClickable());
        assertNull(longPressLabel(oursSaid));
    }

    @Test
    public void in_a_group_the_chip_that_holds_ours_is_selected_and_a_long_press_still_lists_who_reacted()
    {
        final ViewGroup itemView = itemView();
        final List<String> tapped = new ArrayList<>();
        ChatReactionsUiHelper.bind_reactions_row(itemView, reactions(entry(THUMB, A, OWN), entry(HEART, A, B, C, D)),
                                                 GROUP, tapped::add);
        settle();
        final ViewGroup chips = chipsOf(itemView);
        assertEquals(2, chips.getChildCount());
        final LinearLayout withFaces = (LinearLayout) chips.getChildAt(0);
        final TextView counted = (TextView) chips.getChildAt(1);

        final AccessibilityNodeInfo facesSaid = said(withFaces);
        assertEquals(BUTTON, String.valueOf(facesSaid.getClassName()));
        assertTrue(OURS_NOT_SELECTED, facesSaid.isSelected());
        // Its words are those of the chip, the emoji and the names (AirReactionFacesTest).
        assertEquals(String.valueOf(withFaces.getContentDescription()),
                     String.valueOf(facesSaid.getContentDescription()));
        assertTrue(String.valueOf(facesSaid.getContentDescription()).startsWith(THUMB + ", "));
        assertEquals("Who reacted", longPressLabel(facesSaid));

        final AccessibilityNodeInfo countedSaid = said(counted);
        assertEquals(BUTTON, String.valueOf(countedSaid.getClassName()));
        assertFalse(THEIRS_SELECTED, countedSaid.isSelected());
        assertEquals(HEART + " 4", String.valueOf(countedSaid.getText()));
        assertEquals("Who reacted", longPressLabel(countedSaid));

        withFaces.performClick();
        counted.performClick();
        assertEquals(Arrays.asList(THUMB, HEART), tapped);
    }

    @Test
    public void a_new_binding_moves_the_selected_state_with_our_reaction()
    {
        final ViewGroup itemView = itemView();
        ChatReactionsUiHelper.bind_reactions_row(itemView, reactions(entry(THUMB, A, OWN), entry(HEART, B)),
                                                 emoji -> { });
        settle();
        assertTrue(OURS_NOT_SELECTED, said(chipsOf(itemView).getChildAt(0)).isSelected());
        assertFalse(THEIRS_SELECTED, said(chipsOf(itemView).getChildAt(1)).isSelected());

        ChatReactionsUiHelper.bind_reactions_row(itemView, reactions(entry(THUMB, A), entry(HEART, B, OWN)),
                                                 emoji -> { });
        settle();
        assertFalse(THEIRS_SELECTED, said(chipsOf(itemView).getChildAt(0)).isSelected());
        assertTrue(OURS_NOT_SELECTED, said(chipsOf(itemView).getChildAt(1)).isSelected());
    }

    @Test
    public void a_chip_with_no_tap_is_no_button_yet_still_says_it_holds_ours()
    {
        final ViewGroup itemView = itemView();
        ChatReactionsUiHelper.bind_reactions_row(itemView, reactions(entry(THUMB, A, OWN)), null);
        settle();
        final View chip = chipsOf(itemView).getChildAt(0);
        final AccessibilityNodeInfo info = said(chip);
        assertTrue("a chip with no tap does not say it holds our reaction", info.isSelected());
        assertNotEquals(BUTTON, String.valueOf(info.getClassName()));
        assertFalse(chip.isClickable());
    }

    // ---- helpers ----

    /** The row of a message on a screen of its own, closed after the test (Screens). */
    private ViewGroup itemView()
    {
        final Activity screen = screens.build(Activity.class).setup().get();
        final FrameLayout itemView = new FrameLayout(context);
        final AirReactionsLayout chips = new AirReactionsLayout(context);
        chips.setId(R.id.reactions_row);
        itemView.addView(chips);
        screen.setContentView(itemView);
        return itemView;
    }

    private static void settle()
    {
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static ViewGroup chipsOf(final View itemView)
    {
        return itemView.findViewById(R.id.reactions_row);
    }

    private static AccessibilityNodeInfo said(final View view)
    {
        return view.createAccessibilityNodeInfo();
    }

    /** The words TalkBack says for a long press of {@code info}; null when it has none of its own. */
    private static String longPressLabel(final AccessibilityNodeInfo info)
    {
        for (final AccessibilityNodeInfo.AccessibilityAction action : info.getActionList())
        {
            if (action.getId() == AccessibilityNodeInfo.ACTION_LONG_CLICK && action.getLabel() != null)
            {
                return action.getLabel().toString();
            }
        }
        return null;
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
