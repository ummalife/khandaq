package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAccessibilityManager;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.File;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (accessibility A-14, WCAG 2.5.7, 2.1.1): Move earlier and Move later at the sides of the preview's strip move
 * the item on screen one place, by the code a drag moves its thumbnail with, for a finger that does not drag, a switch
 * and a keyboard. None for one item; each off and dimmed at its end. The focus on a button, TalkBack's or a keyboard's,
 * stays on it: at an end TalkBack's stays on the button, now off, and a keyboard's goes to the other one. With TalkBack
 * on, the counter says the new place once, "2 of 3"; nothing to a finger or a switch. The screen is not built from the
 * app's resources in a JVM test here: the buttons and the counter run on a plain activity, the app's words read from
 * res/values (GroupRelayedHistoryTest.AppStrings), and the layout and the wiring are read from the sources;
 * MediaPreviewMovesDeviceTest checks it on the screen on a device.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MediaPreviewMovesTest
{
    private static final String SCREEN = "src/main/java/com/zoffcc/applications/trifa/MediaSendPreviewActivity.java";
    private static final String RES = "src/main/res/";

    private AccessibilityManager accessibility;

    @Before
    public void setUp() throws Exception
    {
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
    public void the_buttons_stand_at_the_sides_of_the_strip_named_as_its_actions_and_the_bottom_grows_by_nothing()
            throws Exception
    {
        final Document screen = xml(RES + "layout/activity_media_send_preview.xml");
        final Element strip = byId(screen, "media_preview_thumbs");
        final Element row = (Element) strip.getParentNode();
        assertEquals("FrameLayout", row.getTagName());
        assertEquals(Arrays.asList("media_preview_earlier", "media_preview_thumbs", "media_preview_later"),
                     ids(children(row)));
        assertEquals("match_parent", row.getAttribute("android:layout_width"));
        assertEquals("wrap_content", row.getAttribute("android:layout_height"));
        assertEquals("the row on the media shade", "?attr/kqMediaShade",
                     ((Element) row.getParentNode()).getAttribute("android:background"));
        // The strip in the middle, as the kit's, between the buttons: a long one scrolls there.
        assertEquals("wrap_content", strip.getAttribute("android:layout_width"));
        assertEquals("center_horizontal", strip.getAttribute("android:layout_gravity"));
        assertEquals("@dimen/kq_space_64", strip.getAttribute("android:layout_height"));
        assertEquals("@dimen/kq_size_target_android", strip.getAttribute("android:layout_marginStart"));
        assertEquals("@dimen/kq_size_target_android", strip.getAttribute("android:layout_marginEnd"));

        final String[][] buttons = {
                {"media_preview_earlier", "start|center_vertical", "@drawable/kq_ic_arrow_left",
                 "@string/album_move_earlier"},
                {"media_preview_later", "end|center_vertical", "@drawable/kq_ic_arrow_right",
                 "@string/album_move_later"}};
        for (final String[] each : buttons)
        {
            final Element button = byId(screen, each[0]);
            assertEquals(each[0], "ImageButton", button.getTagName());
            assertEquals(each[0], each[1], button.getAttribute("android:layout_gravity"));
            assertEquals(each[0], each[2], button.getAttribute("android:src"));
            assertEquals(each[0] + ": the words of the thumbnails' action", each[3],
                         button.getAttribute("android:contentDescription"));
            assertEquals(each[0], "@dimen/kq_size_target_android", button.getAttribute("android:layout_width"));
            assertEquals(each[0], "@dimen/kq_size_target_android", button.getAttribute("android:layout_height"));
            assertEquals(each[0], "?attr/selectableItemBackgroundBorderless",
                         button.getAttribute("android:background"));
            assertEquals(each[0], "@dimen/kq_space_12", button.getAttribute("android:padding"));
            assertEquals(each[0], "?attr/kqFixedWhite", button.getAttribute("app:tint"));
            assertEquals(each[0] + ": gone until the screen shows two items or more", "gone",
                         button.getAttribute("android:visibility"));
            // An arrow that mirrors in a language read right to left, as the strip's order does.
            final String glyph = each[2].substring("@drawable/".length());
            assertTrue(glyph, read(RES + "drawable/" + glyph + ".xml").contains("android:autoMirrored=\"true\""));
        }
        // A button is no higher than the strip: the row stands as high as the strip stood, and the pager over the
        // bottom keeps its room.
        final String dimens = read(RES + "values/kq_dimens.xml");
        assertTrue(dimens.contains("<dimen name=\"kq_size_target_android\">48dp</dimen>"));
        assertTrue(dimens.contains("<dimen name=\"kq_space_64\">64dp</dimen>"));
        assertEquals("@dimen/kq_space_6", row.getAttribute("android:layout_marginBottom"));
        assertEquals("", strip.getAttribute("android:layout_marginBottom"));
        assertEquals("150dp", byId(screen, "media_preview_pager").getAttribute("android:layout_marginBottom"));
    }

    @Test
    public void the_buttons_show_for_two_items_or_more_each_off_and_dimmed_at_its_end()
    {
        final Moves moves = new Moves();
        moves.show(0, 1);
        assertEquals("one item: neither", View.GONE, moves.earlier.getVisibility());
        assertEquals(View.GONE, moves.later.getVisibility());

        moves.show(0, 3);
        assertMoves(moves, false, true);
        moves.show(1, 3);
        assertMoves(moves, true, true);
        moves.show(2, 3);
        assertMoves(moves, true, false);
        moves.show(1, 2);
        assertMoves(moves, true, false);
        moves.show(0, 2);
        assertMoves(moves, false, true);

        // One left once the others are removed: neither again.
        moves.show(0, 1);
        assertEquals(View.GONE, moves.earlier.getVisibility());
        assertEquals(View.GONE, moves.later.getVisibility());
    }

    @Test
    public void a_keyboards_focus_stays_on_the_button_and_goes_to_the_other_one_at_its_end()
    {
        final Moves moves = new Moves();
        moves.show(0, 3);
        assertFalse("a keyboard's window", moves.later.isInTouchMode());
        assertTrue(moves.later.requestFocus());

        moves.show(1, 3);
        assertTrue("Move later keeps the focus", moves.later.isFocused());
        moves.show(2, 3);
        assertFalse(moves.later.isEnabled());
        assertTrue("Move later is off at the end: Move earlier holds the focus, not " + moves.focused(),
                   moves.earlier.isFocused());
        moves.show(1, 3);
        assertTrue("Move earlier keeps the focus", moves.earlier.isFocused());
        moves.show(0, 3);
        assertFalse(moves.earlier.isEnabled());
        assertTrue("Move earlier is off at the start: Move later holds the focus, not " + moves.focused(),
                   moves.later.isFocused());

        // A focus that stood elsewhere moves nowhere.
        assertTrue(moves.send.requestFocus());
        moves.show(1, 3);
        moves.show(2, 3);
        assertTrue(moves.send.isFocused());
    }

    @Test
    public void talkbacks_focus_stays_on_the_button_even_off_at_its_end()
    {
        spoken();
        InstrumentationRegistry.getInstrumentation().setInTouchMode(true);
        final Moves moves = new Moves();
        moves.show(1, 3);
        assertTrue(moves.later.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        final int before = told();
        // Read before the window's next traversal: a window Robolectric does not show (getWindowVisibility GONE)
        // drops TalkBack's focus at each one (ViewRootImpl.performTraversals). The device test reads it later.
        MediaSendPreviewActivity.showMoves(moves.earlier, moves.later, 2, 3);
        assertFalse(moves.later.isEnabled());
        assertTrue("TalkBack's focus on Move later, which says it is off: the end", focused(moves.later));
        assertEquals("given to no other", Collections.emptyList(), focusedSince(before));
        assertFalse("no keyboard's focus asked for", moves.earlier.isFocused());
    }

    @Test
    public void the_counter_says_the_new_place_once_with_talkback_on()
    {
        spoken();
        final Moves moves = new Moves();
        moves.counter.setText("2 / 3");
        MediaSendPreviewActivity.sayMoved(moves.activity, moves.spoken, 1, 3);
        idle();
        assertEquals("the words of a thumbnail's place, not the slash it shows", Collections.singletonList("2 of 3"),
                     moves.told);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(SpokenOnce.SAYING_MS + 100L));
        assertEquals("said once", Collections.singletonList("2 of 3"), moves.told);
        assertEquals(View.ACCESSIBILITY_LIVE_REGION_NONE, moves.counter.getAccessibilityLiveRegion());
        assertNull(moves.counter.getContentDescription());

        // The next move says its place, once too.
        moves.counter.setText("3 / 3");
        MediaSendPreviewActivity.sayMoved(moves.activity, moves.spoken, 2, 3);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(SpokenOnce.SAYING_MS + 100L));
        assertEquals(Arrays.asList("2 of 3", "3 of 3"), moves.told);
    }

    @Test
    public void a_finger_or_a_switch_hears_nothing()
    {
        final Moves moves = new Moves();
        moves.counter.setText("2 / 3");
        MediaSendPreviewActivity.sayMoved(moves.activity, moves.spoken, 1, 3);
        // A service on that explores nothing by touch, as Switch Access or Voice Access: the counter shows the place.
        shadowOf(accessibility).setEnabled(true);
        MediaSendPreviewActivity.sayMoved(moves.activity, moves.spoken, 1, 3);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(SpokenOnce.SAYING_MS + 100L));
        assertEquals(Collections.emptyList(), moves.told);
        assertEquals(View.ACCESSIBILITY_LIVE_REGION_NONE, moves.counter.getAccessibilityLiveRegion());
        assertNull(moves.counter.getContentDescription());
    }

    @Test
    public void the_buttons_move_the_item_on_screen_by_the_code_of_a_drag()
    {
        final String code = bare(read(SCREEN));
        // Found before the counter shows "1 / N" first, which shows them too.
        assertInOrder(code, "earlierButton=findViewById(R.id.media_preview_earlier);",
                      "laterButton=findViewById(R.id.media_preview_later);",
                      "earlierButton.setOnClickListener(v->moveShown(-1));",
                      "laterButton.setOnClickListener(v->moveShown(1));", "updateCounter(0);");
        // The item on screen goes one place by the code of a drag, stays on screen, and the strip shows it.
        assertInOrder(body(code, "privatevoidmoveShown(finalintstep)"), "finalintfrom=pager.getCurrentItem();",
                      "finalintto=from+step;", "if(!movable(from,step,uris.size())||!moveItem(from,to)){return;}",
                      "placesChanged();", "pager.setCurrentItem(to,false);", "thumbs.scrollToPosition(to);",
                      "sayMoved(this,counterSpoken,to,uris.size());");
        assertTrue("a drag's step moves by the same code",
                   body(code, "publicbooleanonMove(").contains("if(!moveItem(a,b)){returnfalse;}"));
        // The buttons follow the item on screen and how many go wherever "n / N" does: a page turned, an item moved,
        // added or removed, a drag let go.
        assertEquals("{counterView.setText(getString(R.string.media_send_counter_format,position+1,uris.size()));"
                     + "showMoves(earlierButton,laterButton,position,uris.size());}",
                     body(code, "privatevoidupdateCounter(finalintposition)"));
        assertTrue(body(code, "publicvoidonPageSelected(intposition)").contains("updateCounter(position);"));
    }

    // ------------------------------------------------------------------------------------------------ helpers

    /**
     * The strip's row as the screen has it, Move earlier and Move later at its sides, with Close first, the counter and
     * Send, on a plain activity with the app's words: a keyboard's focus that a control going off loses goes to Close,
     * not to a button of the row. Each change of the counter that tells its words as a live region is kept as it goes
     * out to the window, as SpokenOnceTest keeps them.
     */
    private static final class Moves
    {
        final Activity activity = Robolectric.buildActivity(Words.class).setup().get();
        final ImageButton close = button("Close");
        final ImageButton earlier = button("Move earlier");
        final ImageButton later = button("Move later");
        final ImageButton send = button("Send");
        final TextView counter = new TextView(activity);
        final SpokenOnce spoken = new SpokenOnce(counter);
        /** The words the counter told, in order. */
        final List<String> told = new ArrayList<>();

        Moves()
        {
            final LinearLayout page = new LinearLayout(activity)
            {
                @Override
                public boolean requestSendAccessibilityEvent(final View child, final AccessibilityEvent event)
                {
                    if ((child == counter) && (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
                        && ((event.getContentChangeTypes()
                             & AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION) != 0)
                        && (counter.getAccessibilityLiveRegion() != View.ACCESSIBILITY_LIVE_REGION_NONE))
                    {
                        told.add(String.valueOf(event.getContentDescription()));
                    }
                    return super.requestSendAccessibilityEvent(child, event);
                }
            };
            close.setVisibility(View.VISIBLE);
            send.setVisibility(View.VISIBLE);
            page.addView(close);
            page.addView(counter);
            page.addView(earlier);
            page.addView(later);
            page.addView(send);
            activity.setContentView(page);
            idle();
        }

        void show(final int position, final int count)
        {
            MediaSendPreviewActivity.showMoves(earlier, later, position, count);
            idle();
        }

        /** The control a keyboard's focus stands on, by its name. */
        String focused()
        {
            for (final View each : new View[]{close, earlier, later, send})
            {
                if (each.isFocused())
                {
                    return String.valueOf(each.getContentDescription());
                }
            }
            return "none";
        }

        private ImageButton button(final String name)
        {
            final ImageButton button = new ImageButton(activity);
            button.setContentDescription(name);
            button.setVisibility(View.GONE);
            return button;
        }
    }

    /** A plain activity with the app's words: "2 of 3" is its string. */
    public static class Words extends Activity
    {
        @Override
        protected void attachBaseContext(final Context base)
        {
            super.attachBaseContext(new GroupRelayedHistoryTest.AppStrings(base));
        }
    }

    private static void assertMoves(final Moves moves, final boolean earlier, final boolean later)
    {
        final Object[][] buttons = {{moves.earlier, earlier}, {moves.later, later}};
        for (final Object[] each : buttons)
        {
            final ImageButton button = (ImageButton) each[0];
            final boolean on = (Boolean) each[1];
            final String name = String.valueOf(button.getContentDescription());
            assertEquals(name + " shown", View.VISIBLE, button.getVisibility());
            assertEquals(name + " on", on, button.isEnabled());
            assertEquals(name + " dimmed while off", on ? 1f : AirChatPanel.DISABLED_ALPHA, button.getAlpha(), 0f);
        }
    }

    /** TalkBack on: the screen reader of touch exploration. */
    private void spoken()
    {
        shadowOf(accessibility).setEnabled(true);
        shadowOf(accessibility).setTouchExplorationEnabled(true);
    }

    private int told()
    {
        return shadowOf(accessibility).getSentAccessibilityEvents().size();
    }

    /** The names of the controls TalkBack's focus was given to after the first {@code before} events. */
    private List<String> focusedSince(final int before)
    {
        final List<AccessibilityEvent> events = shadowOf(accessibility).getSentAccessibilityEvents();
        final List<String> focused = new ArrayList<>();
        for (int i = before; i < events.size(); i++)
        {
            final AccessibilityEvent event = events.get(i);
            if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
            {
                focused.add(String.valueOf(event.getContentDescription()));
            }
        }
        return focused;
    }

    /** Whether TalkBack's focus stands on {@code view}, as an accessibility service reads it. */
    private static boolean focused(final View view)
    {
        final AccessibilityNodeInfo info = view.createAccessibilityNodeInfo();
        try
        {
            return info.isAccessibilityFocused();
        }
        finally
        {
            info.recycle();
        }
    }

    private static void idle()
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100L));
    }

    private static Document xml(final String path) throws Exception
    {
        File file = new File(path);
        if (!file.isFile())
        {
            file = new File("app/" + path);
        }
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file);
    }

    private static Element byId(final Document document, final String id)
    {
        final NodeList all = document.getElementsByTagName("*");
        for (int i = 0; i < all.getLength(); i++)
        {
            final Element each = (Element) all.item(i);
            if (("@+id/" + id).equals(each.getAttribute("android:id")))
            {
                return each;
            }
        }
        throw new AssertionError(id + " not found");
    }

    private static List<Element> children(final Element parent)
    {
        final List<Element> elements = new ArrayList<>();
        final NodeList nodes = parent.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++)
        {
            if (nodes.item(i).getNodeType() == Node.ELEMENT_NODE)
            {
                elements.add((Element) nodes.item(i));
            }
        }
        return elements;
    }

    private static List<String> ids(final List<Element> elements)
    {
        final List<String> ids = new ArrayList<>();
        for (final Element each : elements)
        {
            ids.add(each.getAttribute("android:id").replace("@+id/", ""));
        }
        return ids;
    }
}
