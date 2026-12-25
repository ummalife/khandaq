package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.platform.app.InstrumentationRegistry;

import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAccessibilityManager;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.File;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (accessibility A-12, WCAG 2.5.1, 2.1.1): Previous and Next of the viewer's bottom bar, beside "2 of 5", turn
 * the page of an album or of a chat's gallery as a throw sideways does, for a tap, a screen reader's double tap, a
 * switch and a keyboard's Enter: under TalkBack a swipe is the reader's own gesture, so the other items could not be
 * reached. Each is off and dimmed at its end; one item has neither. The focus that stood on one of them, TalkBack's or
 * a keyboard's, stands on it on the page that comes, which says its new place once with TalkBack on; a focus that stood
 * elsewhere moves nowhere. A second tap before the page comes opens it no second time. The viewers are not built from
 * the app's resources in a JVM test here: the turns run on plain activities with the bar's buttons and its line of the
 * page, the app's words read from res/values (GroupRelayedHistoryTest.AppStrings), and the layouts are read from the
 * resources; MediaViewerTurnsDeviceTest checks it in the viewers on a device.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MediaViewerTurnsTest
{
    private static final String VIEWER = "src/main/java/com/zoffcc/applications/trifa/MediaAlbumViewer.java";
    private static final String RES = "src/main/res/";

    @Rule
    public final Screens screens = new Screens();

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private AccessibilityManager accessibility;
    /** Three photos of ours that are here, as the chat's album has them. */
    private final List<Object> rows = new ArrayList<>();

    @Before
    public void setUp() throws Exception
    {
        accessibility = ShadowAccessibilityManager.getInstance(ApplicationProvider.getApplicationContext());
        for (int i = 0; i < 3; i++)
        {
            final File file = folder.newFile("item-" + (i + 1) + ".jpg");
            Files.write(file.toPath(), new byte[]{1, 2, 3});
            final Message m = new Message();
            m.id = 701 + i;
            m.direction = 1;
            m.filename_fullpath = file.getAbsolutePath();
            m.text = file.getName();
            rows.add(m);
        }
    }

    @After
    public void tearDown()
    {
        shadowOf(accessibility).setTouchExplorationEnabled(false);
        shadowOf(accessibility).setEnabled(false);
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false);
    }

    @Test
    public void a_page_turns_one_item_but_past_an_end()
    {
        assertFalse(MediaAlbumViewer.turns(0, -1, 3));
        assertTrue(MediaAlbumViewer.turns(0, 1, 3));
        assertTrue(MediaAlbumViewer.turns(1, -1, 3));
        assertTrue(MediaAlbumViewer.turns(1, 1, 3));
        assertTrue(MediaAlbumViewer.turns(2, -1, 3));
        assertFalse(MediaAlbumViewer.turns(2, 1, 3));
        // One item turns nowhere; a place out of the pages neither.
        assertFalse(MediaAlbumViewer.turns(0, 1, 1));
        assertFalse(MediaAlbumViewer.turns(0, -1, 1));
        assertFalse(MediaAlbumViewer.turns(3, -1, 3));
        assertFalse(MediaAlbumViewer.turns(-1, 1, 3));
    }

    @Test
    public void previous_and_next_show_on_a_viewer_that_pages_each_off_and_dimmed_at_its_end()
    {
        final Viewer first = openOn(0, "1");
        assertTurns(first, false, true);
        first.next.performClick();
        final Viewer second = opened("2");
        assertTurns(second, true, true);
        second.next.performClick();
        final Viewer third = opened("3");
        assertTurns(third, true, false);
        // The page shown before goes as the next one is up.
        assertTrue(first.activity.isFinishing());
        assertTrue(second.activity.isFinishing());
        assertFalse(third.activity.isFinishing());
        third.previous.performClick();
        assertTurns(opened("2 again"), true, true);
    }

    @Test
    public void one_item_and_a_viewer_of_no_album_have_neither()
    {
        MediaAlbumViewer.pages(chat(), rows.subList(0, 1), places(1), captions(1), 0);
        final Viewer one = opened("one");
        assertEquals(View.GONE, one.previous.getVisibility());
        assertEquals(View.GONE, one.next.getVisibility());
        // A photo of no album: no page waits for its viewer.
        final Viewer alone = new Viewer(screens.build(Shown.class).setup(), "alone");
        MediaAlbumViewer.attach(alone.activity, 701L, null);
        assertEquals(View.GONE, alone.previous.getVisibility());
        assertEquals(View.GONE, alone.next.getVisibility());
    }

    @Test
    public void a_tap_opens_the_item_before_or_after_and_a_second_tap_before_it_comes_opens_nothing_more()
    {
        final Viewer first = openOn(0, "1");
        first.previous.performClick();
        assertNull("nothing before the first", started());
        first.next.performClick();
        first.next.performClick();
        final Intent next = started();
        assertEquals(702L, idOf(next));
        assertNull("the item after opened once", started());

        final Viewer second = attached(next, "2");
        second.previous.performClick();
        assertEquals(701L, idOf(started()));
        // The other way while that one comes: it goes, and the page that comes last is the one shown.
        second.next.performClick();
        assertEquals(703L, idOf(started()));
        assertNull(started());
    }

    @Test
    public void a_keyboards_focus_stays_on_the_button_and_goes_to_the_other_one_at_an_end()
    {
        final Viewer first = openOn(0, "1");
        assertFalse("a keyboard's window", first.next.isInTouchMode());
        assertTrue(first.next.requestFocus());
        first.next.performClick();
        final Viewer second = opened("2");
        assertTrue("Next holds the focus on the page that came", second.next.isFocused());

        second.next.performClick();
        final Viewer third = opened("3");
        assertFalse(third.next.isEnabled());
        assertTrue("Next is off at the end: Previous holds the focus", third.previous.isFocused());

        third.previous.performClick();
        assertTrue(opened("2 again").previous.isFocused());
    }

    @Test
    public void talkbacks_focus_stays_on_the_button_even_off_at_an_end()
    {
        spoken();
        final Viewer first = openOn(0, "1");
        assertTrue(first.next.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        int before = told();
        assertTrue(first.next.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
        final Viewer second = opened("2");
        assertEquals("TalkBack's focus on Next of the page that came, and on no other",
                     Collections.singletonList("Next 2"), focusedSince(before));

        assertTrue(second.next.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        before = told();
        assertTrue(second.next.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
        final Viewer third = opened("3");
        assertFalse(third.next.isEnabled());
        assertEquals("on Next, which says it is off: the end", Collections.singletonList("Next 3"),
                     focusedSince(before));

        assertTrue(third.previous.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        before = told();
        assertTrue(third.previous.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
        opened("2 again");
        assertEquals(Collections.singletonList("Previous 2 again"), focusedSince(before));
    }

    @Test
    public void a_focus_that_stood_elsewhere_moves_nowhere()
    {
        spoken();
        final Viewer first = openOn(0, "1");
        assertTrue(first.share.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        final int before = told();
        // Next at a tap of a switch or of Voice Access, while TalkBack's focus stands on Share.
        first.next.performClick();
        final Viewer second = opened("2");
        assertEquals(Collections.emptyList(), focusedSince(before));
        assertFalse(second.next.isFocused());

        // A finger's tap, no screen reader: no focus either.
        shadowOf(accessibility).setTouchExplorationEnabled(false);
        shadowOf(accessibility).setEnabled(false);
        InstrumentationRegistry.getInstrumentation().setInTouchMode(true);
        final Viewer again = openOn(0, "1 again");
        assertTrue("a finger's window", again.next.isInTouchMode());
        again.next.performClick();
        final Viewer then = opened("2 then");
        assertFalse(then.next.isFocused());
        assertFalse(then.previous.isFocused());
    }

    @Test
    public void both_viewers_have_previous_and_next_beside_the_page_gone_until_a_viewer_pages()
    {
        for (final String name : new String[]{"activity_imageviewer.xml", "activity_media_viewer.xml"})
        {
            final Element bar = bottomBar(xml(RES + "layout/" + name));
            final List<Element> kids = children(bar);
            assertEquals(name, Arrays.asList("@+id/media_viewer_share", "@+id/media_viewer_previous",
                                             "@+id/media_viewer_where", "@+id/media_viewer_next",
                                             "@+id/media_viewer_save"), ids(kids));
            final String[][] buttons = {{"@string/album_viewer_previous", "@drawable/kq_ic_chevron_left"},
                                        {"@string/album_viewer_next", "@drawable/kq_ic_chevron_right"}};
            for (int i = 0; i < 2; i++)
            {
                final Element button = kids.get(1 + 2 * i);
                assertEquals(name, "ImageButton", button.getTagName());
                assertEquals(name, buttons[i][0], button.getAttribute("android:contentDescription"));
                assertEquals(name, buttons[i][1], button.getAttribute("android:src"));
                assertEquals(name, "gone", button.getAttribute("android:visibility"));
                // As Share and Save: the target of a finger, the tint and the press of the bar.
                for (final String attribute : new String[]{"android:layout_width", "android:layout_height",
                                                           "android:background", "android:padding", "app:tint"})
                {
                    assertEquals(name + " " + attribute, kids.get(0).getAttribute(attribute),
                                 button.getAttribute(attribute));
                }
            }
            assertEquals("@dimen/kq_size_target_android", kids.get(1).getAttribute("android:layout_width"));
        }
        // The chevrons mirror in a language read right to left, as the order of the pages does.
        for (final String chevron : new String[]{"kq_ic_chevron_left.xml", "kq_ic_chevron_right.xml"})
        {
            assertEquals(chevron, "true",
                         xml(RES + "drawable/" + chevron).getDocumentElement().getAttribute("android:autoMirrored"));
        }
    }

    @Test
    public void a_page_turned_says_its_new_place_once_with_talkback_on_as_its_window_has_the_focus()
    {
        spoken();
        final Viewer first = openOn(0, "1");
        first.focus(true);
        assertEquals("1 of 3", first.where.getText().toString());
        assertEquals("the page the chat opened says nothing: TalkBack reads the window that comes",
                     Collections.emptyList(), first.told);

        first.next.performClick();
        final Viewer second = opened("2");
        assertEquals("2 of 3", second.where.getText().toString());
        assertEquals("nothing while its window has not the focus", Collections.emptyList(), second.told);
        second.focus(true);
        assertEquals(Collections.singletonList("2 of 3"), second.told);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(SpokenOnce.SAYING_MS + 100L));
        // A page of a lock that comes over it and goes: no second time.
        second.focus(false);
        second.focus(true);
        assertEquals("said once", Collections.singletonList("2 of 3"), second.told);
        assertEquals(View.ACCESSIBILITY_LIVE_REGION_NONE, second.where.getAccessibilityLiveRegion());
        assertNull(second.where.getContentDescription());

        // A window that has the focus as the page comes says it at once.
        second.previous.performClick();
        final Intent back = started();
        assertNotNull(back);
        assertNull(started());
        assertEquals(Collections.singletonList("1 of 3"), attached(back, "1 again", true).told);
    }

    @Test
    public void a_page_turned_by_a_switch_or_a_finger_says_nothing()
    {
        // A service on that explores nothing by touch, as Switch Access or Voice Access: the page shows its place.
        shadowOf(accessibility).setEnabled(true);
        final Viewer first = openOn(0, "1");
        first.next.performClick();
        final Viewer second = opened("2");
        second.focus(true);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(SpokenOnce.SAYING_MS + 100L));
        assertEquals("2 of 3", second.where.getText().toString());
        assertEquals(Collections.emptyList(), second.told);
        assertEquals(View.ACCESSIBILITY_LIVE_REGION_NONE, second.where.getAccessibilityLiveRegion());
        assertNull(second.where.getContentDescription());
    }

    @Test
    public void a_throw_turns_by_the_code_of_previous_and_next()
    {
        final String code = bare(read(VIEWER));
        final String attach = body(code,
                                   "staticvoidattach(finalActivityactivity,finallongmessageId,finalPhotoViewphoto)");
        assertTrue(attach.contains("publicbooleanonFling(finalMotionEventdown,finalMotionEventup,finalfloatvx,"));
        assertTrue(attach.contains("returnturn(activity,page,step);}});"));
    }

    @Test
    public void every_language_has_previous_and_next()
    {
        final List<String> folders = new ArrayList<>();
        final File[] all = new File(new File(RES).isDirectory() ? RES : "app/" + RES).listFiles();
        assertNotNull(all);
        for (final File each : all)
        {
            if (each.getName().startsWith("values") && new File(each, "strings_album.xml").isFile())
            {
                folders.add(each.getName());
            }
        }
        assertTrue("the app's 37 languages: " + folders.size(), folders.size() >= 37);
        for (final String each : folders)
        {
            final String album = read(RES + each + "/strings_album.xml");
            for (final String key : new String[]{"album_viewer_previous", "album_viewer_next"})
            {
                final int at = album.indexOf("<string name=\"" + key + "\">");
                assertTrue(each + ": " + key, at >= 0);
                assertTrue(each + ": " + key + " has words", album.indexOf("</string>", at)
                                                             > at + ("<string name=\"" + key + "\">").length());
            }
        }
        final String en = read(RES + "values/strings_album.xml");
        assertTrue(en.contains("<string name=\"album_viewer_previous\">Previous</string>"));
        assertTrue(en.contains("<string name=\"album_viewer_next\">Next</string>"));
        final String ru = read(RES + "values-ru/strings_album.xml");
        assertTrue(ru.contains("<string name=\"album_viewer_previous\">Предыдущее</string>"));
        assertTrue(ru.contains("<string name=\"album_viewer_next\">Следующее</string>"));
    }

    // ---- the means ----

    /**
     * A viewer's bottom bar as its layout leaves it before the viewer attaches: Share, Previous, the line of the page
     * and Next, Previous and Next gone. Each change of the line that tells its words as a live region is kept as it
     * goes out to the window, as SpokenOnceTest keeps them.
     */
    private static final class Viewer
    {
        final ActivityController<Shown> controller;
        final Activity activity;
        final ImageButton share;
        final ImageButton previous;
        final TextView where;
        final ImageButton next;
        /** The words the line of the page told, in order. */
        final List<String> told = new ArrayList<>();

        Viewer(final ActivityController<Shown> controller, final String name)
        {
            this.controller = controller;
            activity = controller.get();
            final TextView line = new TextView(activity);
            line.setId(R.id.media_viewer_where);
            where = line;
            final LinearLayout bar = new LinearLayout(activity)
            {
                @Override
                public boolean requestSendAccessibilityEvent(final View child, final AccessibilityEvent event)
                {
                    if ((child == line) && (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
                        && ((event.getContentChangeTypes()
                             & AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION) != 0)
                        && (line.getAccessibilityLiveRegion() != View.ACCESSIBILITY_LIVE_REGION_NONE))
                    {
                        told.add(String.valueOf(event.getContentDescription()));
                    }
                    return super.requestSendAccessibilityEvent(child, event);
                }
            };
            bar.setId(R.id.media_viewer_bottom_bar);
            share = button(activity, R.id.media_viewer_share, "Share " + name);
            share.setVisibility(View.VISIBLE);
            previous = button(activity, R.id.media_viewer_previous, "Previous " + name);
            next = button(activity, R.id.media_viewer_next, "Next " + name);
            bar.addView(share);
            bar.addView(previous);
            bar.addView(line);
            bar.addView(next);
            activity.setContentView(bar);
        }

        /** Its window takes the focus, or a page of a lock over it does. */
        void focus(final boolean has)
        {
            controller.windowFocusChanged(has);
            idle();
        }

        private static ImageButton button(final Activity activity, final int id, final String name)
        {
            final ImageButton button = new ImageButton(activity);
            button.setId(id);
            button.setContentDescription(name);
            button.setVisibility(View.GONE);
            return button;
        }
    }

    /**
     * A viewer with the app's words: "2 of 3" is its string. Its page goes as it closes, as the two viewers' does
     * (MediaViewerClosedTest).
     */
    public static class Shown extends Activity
    {
        @Override
        protected void attachBaseContext(final Context base)
        {
            super.attachBaseContext(new GroupRelayedHistoryTest.AppStrings(base));
        }

        @Override
        protected void onDestroy()
        {
            MediaAlbumViewer.detach(this);
            super.onDestroy();
        }
    }

    private Activity chat()
    {
        return screens.build(Activity.class).setup().get();
    }

    /** The chat opens the viewer on the item {@code at} of the three, and the viewer comes. */
    private Viewer openOn(final int at, final String name)
    {
        MediaAlbumViewer.pages(chat(), rows, places(rows.size()), captions(rows.size()), at);
        return opened(name);
    }

    /** The viewer the last tap opened, come up with its page. */
    private Viewer opened(final String name)
    {
        final Intent intent = started();
        assertNotNull("a viewer opened", intent);
        assertNull("one viewer opened", started());
        return attached(intent, name);
    }

    private Viewer attached(final Intent intent, final String name)
    {
        return attached(intent, name, false);
    }

    /** The viewer that opened, its window with the focus before it attaches when {@code focused}. */
    private Viewer attached(final Intent intent, final String name, final boolean focused)
    {
        assertEquals(ImageviewerActivity_SD.class.getName(), intent.getComponent().getClassName());
        final Viewer viewer = new Viewer(screens.build(Shown.class, intent).setup(), name);
        if (focused)
        {
            viewer.focus(true);
        }
        MediaAlbumViewer.attach(viewer.activity, idOf(intent), null);
        idle();
        return viewer;
    }

    @Nullable
    private static Intent started()
    {
        return shadowOf(RuntimeEnvironment.getApplication()).getNextStartedActivity();
    }

    private static long idOf(final Intent intent)
    {
        return MediaAlbumViewer.idOfCacheKey(intent.getStringExtra("image_cache_key"));
    }

    private static List<int[]> places(final int count)
    {
        final List<int[]> places = new ArrayList<>();
        for (int i = 0; i < count; i++)
        {
            places.add(new int[]{i + 1, count});
        }
        return places;
    }

    private static List<String> captions(final int count)
    {
        return new ArrayList<>(Collections.nCopies(count, (String) null));
    }

    private static void assertTurns(final Viewer viewer, final boolean previous, final boolean next)
    {
        final Object[][] buttons = {{viewer.previous, previous, MediaAlbumViewer.PREVIOUS_KEY},
                                    {viewer.next, next, MediaAlbumViewer.NEXT_KEY}};
        for (final Object[] each : buttons)
        {
            final ImageButton button = (ImageButton) each[0];
            final boolean on = (Boolean) each[1];
            final String name = String.valueOf(button.getContentDescription());
            assertEquals(name + " shown", View.VISIBLE, button.getVisibility());
            assertEquals(name + " on", on, button.isEnabled());
            assertEquals(name + " dimmed while off", on ? 1f : AirChatPanel.DISABLED_ALPHA, button.getAlpha(), 0f);
            assertEquals(name + " keyed", each[2], AirFocusKeep.keyOf(button));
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

    private static void idle()
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100L));
    }

    private static Element bottomBar(final Document layout)
    {
        final NodeList all = layout.getElementsByTagName("LinearLayout");
        for (int i = 0; i < all.getLength(); i++)
        {
            final Element each = (Element) all.item(i);
            if ("@+id/media_viewer_bottom_bar".equals(each.getAttribute("android:id")))
            {
                return each;
            }
        }
        throw new AssertionError("no bottom bar");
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
            ids.add(each.getAttribute("android:id"));
        }
        return ids;
    }

    private static Document xml(final String path)
    {
        try
        {
            final File file = new File(path).isFile() ? new File(path) : new File("app/" + path);
            final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            return factory.newDocumentBuilder().parse(file);
        }
        catch (Exception e)
        {
            throw new AssertionError(path, e);
        }
    }
}
