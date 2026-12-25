package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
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
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.lang.ref.WeakReference;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * A viewer of a photo or a video of an album made again in its place pages on (26.12.2026, APP-13 level 3). The system
 * makes a viewer again for a change the viewers do not take themselves (dark or light, the size of the text or of the
 * display, Bold text, a split screen), and KqActivity.recreate does for a new look. The viewer made then had no page:
 * no "2 of 3", no caption, no Previous and Next for TalkBack, a switch and a keyboard (A-12), and a throw turned
 * nothing. Now the page waits for it (MediaAlbumViewer.detach, attach), apart from a page turned to just before; the
 * page that waits holds nothing of the viewer that went, and the viewer made again says nothing and moves no focus, as
 * its page is the same. A viewer closed for good leaves its page to no one.
 * <p>
 * The two viewers are screens of the app, which no unit test makes (MediaViewerClosedTest reads their onDestroy). A
 * viewer of the test with their bar, Previous, the line of the page and Next, takes its page as it is made and lets it
 * go as it closes, as they do; Robolectric makes it again as the system does, destroyed with isChangingConfigurations
 * (ActivityController.recreate).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MediaViewerRemadeTest
{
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
        // No page of a test before waits for a viewer of this one.
        ReflectionHelpers.setStaticField(MediaAlbumViewer.class, "pending", null);
        ReflectionHelpers.setStaticField(MediaAlbumViewer.class, "remade", null);
        accessibility = ShadowAccessibilityManager.getInstance(ApplicationProvider.getApplicationContext());
        for (int i = 0; i < 3; i++)
        {
            final File file = folder.newFile("item-" + (i + 1) + ".jpg");
            Files.write(file.toPath(), new byte[]{1, 2, 3});
            final Message m = new Message();
            m.id = 951 + i;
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
    }

    @Test
    public void a_viewer_made_again_pages_on_from_where_it_stood()
    {
        final ActivityController<Viewer> viewer = screens.build(Viewer.class, openedOn(1)).setup();
        final Viewer went = viewer.get();
        assertEquals("2 of 3", went.where.getText().toString());

        viewer.recreate();
        final Viewer again = viewer.get();
        assertNotSame(went, again);
        assertEquals("2 of 3", again.where.getText().toString());
        for (final ImageButton turn : new ImageButton[]{again.previous, again.next})
        {
            assertEquals(turn.getContentDescription() + " shown", View.VISIBLE, turn.getVisibility());
            assertTrue(turn.getContentDescription() + " on", turn.isEnabled());
        }
        assertFalse("the viewer that went keeps a page", shown().containsKey(went));
        assertTrue("the viewer made again has no page", shown().containsKey(again));
        // And it turns: Next opens the third photo.
        again.next.performClick();
        final Intent next = started();
        assertNotNull("Next opened nothing", next);
        assertEquals(953L, MediaAlbumViewer.idOfCacheKey(next.getStringExtra("image_cache_key")));
    }

    @Test
    public void a_viewer_closed_for_good_leaves_its_page_to_no_one()
    {
        final Intent photo = openedOn(0);
        final ActivityController<Viewer> closed = screens.build(Viewer.class, photo).setup();
        assertEquals("1 of 3", closed.get().where.getText().toString());
        closed.pause().stop().destroy();

        // The same photo opened alone, not from its album: no page waits for it.
        final Viewer alone = screens.build(Viewer.class, photo).setup().get();
        assertEquals("", alone.where.getText().toString());
        assertEquals(View.GONE, alone.previous.getVisibility());
        assertEquals(View.GONE, alone.next.getVisibility());
    }

    @Test
    public void a_page_goes_to_the_one_viewer_made_again_and_no_other()
    {
        final Intent photo = openedOn(0);
        final ActivityController<Viewer> viewer = screens.build(Viewer.class, photo).setup();
        viewer.recreate();
        assertEquals("1 of 3", viewer.get().where.getText().toString());
        viewer.pause().stop().destroy();

        final Viewer alone = screens.build(Viewer.class, photo).setup().get();
        assertEquals("", alone.where.getText().toString());
        assertEquals(View.GONE, alone.next.getVisibility());
    }

    @Test
    public void a_viewer_made_again_says_nothing_and_moves_no_focus()
    {
        spoken();
        final ActivityController<Viewer> first = screens.build(Viewer.class, openedOn(0)).setup();
        assertTrue(first.get().next.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        assertTrue(first.get().next.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
        final Intent turned = started();
        assertNotNull("Next opened nothing", turned);
        final ActivityController<Viewer> second = screens.build(Viewer.class, turned).setup();
        second.windowFocusChanged(true);
        idle(SpokenOnce.SAYING_MS + 100L);
        // The page a turn brought: TalkBack's focus on its Next, and its new place said once.
        assertEquals(Collections.singletonList("2 of 3"), second.get().told);
        final int before = told();

        second.recreate();
        idle(SpokenOnce.SAYING_MS + 100L);
        final Viewer again = second.get();
        assertEquals("its page", "2 of 3", again.where.getText().toString());
        final List<String> wrong = new ArrayList<>();
        if (!again.told.isEmpty())
        {
            wrong.add("it said " + again.told);
        }
        if (!focusedSince(before).isEmpty())
        {
            wrong.add("it gave TalkBack's focus to " + focusedSince(before));
        }
        assertEquals(Collections.emptyList(), wrong);
    }

    @Test
    public void a_viewer_made_again_is_held_by_nothing_while_its_page_waits()
    {
        final ActivityController<Late> late = screens.build(Late.class, openedOn(0)).setup();
        final WeakReference<Late> went = madeAgain(late);
        for (int i = 0; (i < 10) && (went.get() != null); i++)
        {
            shadowOf(Looper.getMainLooper()).idle();
            System.gc();
        }
        assertNull("the viewer that went is still held", went.get());
        // Its page waited all along: the viewer made then takes it.
        MediaAlbumViewer.attach(late.get(), 951L, null);
        assertTrue("no page waited", shown().containsKey(late.get()));
    }

    @Test
    public void a_page_turned_to_comes_though_the_viewer_turned_from_is_made_again_meanwhile()
    {
        final ActivityController<Viewer> first = screens.build(Viewer.class, openedOn(0)).setup();
        first.get().next.performClick();
        final Intent turned = started();
        assertNotNull("Next opened nothing", turned);
        // Made again before the page turned to comes, as the dark side of the theme comes in at that moment.
        first.recreate();
        assertEquals("1 of 3", first.get().where.getText().toString());

        final Viewer second = screens.build(Viewer.class, turned).setup().get();
        assertEquals("the page turned to is lost", "2 of 3", second.where.getText().toString());
    }

    // ---- the means ----

    /**
     * {@code late} takes its page and is made again; only a weak reference to the viewer that went is given back. On a
     * phone the viewer made then takes the page at once, in its onCreate; here it waits, so what holds it shows.
     */
    private static WeakReference<Late> madeAgain(final ActivityController<Late> late)
    {
        MediaAlbumViewer.attach(late.get(), 951L, null);
        assertTrue("the viewer pages", shown().containsKey(late.get()));
        final WeakReference<Late> went = new WeakReference<>(late.get());
        late.recreate();
        assertNotSame(went.get(), late.get());
        return went;
    }

    /** The chat opens its album on the photo {@code at}: the intent of the viewer the chat starts. */
    private Intent openedOn(final int at)
    {
        final Activity chat = screens.build(Activity.class).setup().get();
        final List<int[]> places = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++)
        {
            places.add(new int[]{i + 1, rows.size()});
        }
        final List<String> captions = new ArrayList<>(Collections.nCopies(rows.size(), (String) null));
        MediaAlbumViewer.pages(chat, rows, places, captions, at);
        final Intent intent = started();
        assertNotNull("the album opened no viewer", intent);
        return intent;
    }

    @Nullable
    private static Intent started()
    {
        return shadowOf(RuntimeEnvironment.getApplication()).getNextStartedActivity();
    }

    private static Map<?, ?> shown()
    {
        return ReflectionHelpers.getStaticField(MediaAlbumViewer.class, "SHOWN");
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
            if (events.get(i).getEventType() == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
            {
                focused.add(String.valueOf(events.get(i).getContentDescription()));
            }
        }
        return focused;
    }

    private static void idle(final long ms)
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }

    /**
     * A viewer as the two of the app are to their album, with their bar as its layout leaves it before the viewer
     * attaches: Previous and Next gone around the line of the page. It takes its page as it is made, in its onCreate,
     * and lets it go as it closes, in its onDestroy; "2 of 3" is the app's string. Each change of the line that tells
     * its words as a live region is kept as it goes out to the window, as MediaViewerTurnsTest keeps them.
     */
    public static class Viewer extends Activity
    {
        /** The words the line of the page told, in order. */
        final List<String> told = new ArrayList<>();
        TextView where;
        ImageButton previous;
        ImageButton next;

        @Override
        protected void attachBaseContext(final Context base)
        {
            super.attachBaseContext(new GroupRelayedHistoryTest.AppStrings(base));
        }

        @Override
        protected void onCreate(final Bundle savedInstanceState)
        {
            super.onCreate(savedInstanceState);
            final TextView line = new TextView(this);
            line.setId(R.id.media_viewer_where);
            where = line;
            final LinearLayout bar = new LinearLayout(this)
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
            previous = button(R.id.media_viewer_previous, "Previous");
            next = button(R.id.media_viewer_next, "Next");
            bar.addView(previous);
            bar.addView(line);
            bar.addView(next);
            setContentView(bar);
            MediaAlbumViewer.attach(this, MediaAlbumViewer.idOfCacheKey(getIntent().getStringExtra("image_cache_key")),
                                    null);
        }

        @Override
        protected void onDestroy()
        {
            MediaAlbumViewer.detach(this);
            super.onDestroy();
        }

        private ImageButton button(final int id, final String name)
        {
            final ImageButton button = new ImageButton(this);
            button.setId(id);
            button.setContentDescription(name);
            button.setVisibility(View.GONE);
            return button;
        }
    }

    /** A viewer that takes its page when the test says, not in its onCreate; it lets it go as it closes. */
    public static class Late extends Activity
    {
        @Override
        protected void onDestroy()
        {
            MediaAlbumViewer.detach(this);
            super.onDestroy();
        }
    }
}
