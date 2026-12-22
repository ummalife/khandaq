package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAccessibilityManager;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (MED-20, task 35b, docs/LARGE-FILES.md section 11.1): a video of theirs the person asked for before its
 * bytes, by a tap on its box or by Accept or Download again of its row, is said to TalkBack once it is all here, "Video
 * downloaded", an announcement, while its bubble is on the screen, as on iOS (TheirVideosAskedFor). The row of a
 * member's video stands in a window here, with TalkBack on, and what TalkBack is given is read back.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class TheirVideosAskedForTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";
    private static final String WORDS = "Video downloaded";
    /** Each test its own message: what one asked for is never another's. */
    private static long nextId = 4711L;
    private ActivityController<Activity> screen;
    private Context context;
    private FrameLayout row;
    private GroupMessage m;
    private AccessibilityManager accessibility;
    private int mode;

    @Before
    public void setUp() throws Exception
    {
        screen = Robolectric.buildActivity(Activity.class).setup();
        context = TheirFileBeforeBytesTest.appResources(screen.get());
        row = newRow();
        screen.get().setContentView(row);
        screen.windowFocusChanged(true);
        shadowOf(Looper.getMainLooper()).idle();
        m = new GroupMessage();
        m.id = nextId++;
        m.direction = 0;
        m.file_name = "street.mp4";
        m.text = "street.mp4";
        m.filename_fullpath = new File(context.getFilesDir(), "street.mp4").getAbsolutePath();
        m.filesize = 48_000_000L;
        m.msg_id_hash = "5E2B7C9A1D3F4E6B8A0C2E4F6A8B0D2F4A6C8E0B2D4F6A8C0E2B4D6F8A0C2E4B";
        m.group_identifier = "039203739b2bffc883e555daffff338d256b804833621728ff59de88f7d93a78";
        mode = MainActivity.PREF__attachment_download_mode;
        accessibility = ShadowAccessibilityManager.getInstance(context);
        shadowOf(accessibility).setEnabled(true);
        assertTrue("the row is in the window", row.isAttachedToWindow());
        assertTrue("the window is in front", row.hasWindowFocus());
    }

    @After
    public void tearDown()
    {
        MainActivity.PREF__attachment_download_mode = mode;
        shadowOf(accessibility).setEnabled(false);
    }

    @Test
    public void a_video_asked_for_by_a_tap_on_its_box_is_said_once_it_is_all_here_while_its_bubble_is_on_the_screen()
    {
        draw(row, ChatTransferProgressHelper.Phase.TRANSFERRING, 9_000_000L);
        box(row).performClick();
        draw(row, ChatTransferProgressHelper.Phase.TRANSFERRING, 30_000_000L);
        assertEquals("nothing is said while it comes", 0, said().size());
        draw(row, ChatTransferProgressHelper.Phase.COMPLETE, m.filesize);
        assertEquals(List.of(WORDS), said());
        draw(row, ChatTransferProgressHelper.Phase.COMPLETE, m.filesize);
        assertEquals("said once", List.of(WORDS), said());
    }

    @Test
    public void the_box_of_a_video_on_its_way_asks_for_it_and_never_stops_it()
    {
        // Under way, and waiting for its sender: the tap asks for it, Cancel of its row stops it.
        for (final ChatTransferProgressHelper.Phase phase : new ChatTransferProgressHelper.Phase[]{
                ChatTransferProgressHelper.Phase.TRANSFERRING, ChatTransferProgressHelper.Phase.PENDING})
        {
            draw(row, phase, 9_000_000L);
            final View.OnClickListener tap = shadowOf(box(row)).getOnClickListener();
            assertNotNull(phase + ": the box asks for it", tap);
            assertTrue(box(row).isClickable());
            final TextView cancel = row.findViewById(R.id.air_file_cancel);
            assertEquals(View.VISIBLE, cancel.getVisibility());
            assertNotNull(shadowOf(cancel).getOnClickListener());
            assertNotSame(phase + ": the box never cancels it", shadowOf(cancel).getOnClickListener(), tap);
        }
        box(row).performClick();
        draw(row, ChatTransferProgressHelper.Phase.TRANSFERRING, 30_000_000L);
        assertEquals("still on its way, as it was", 0, said().size());
        draw(row, ChatTransferProgressHelper.Phase.COMPLETE, m.filesize);
        assertEquals(List.of(WORDS), said());
    }

    @Test
    public void one_not_asked_for_is_not_said()
    {
        draw(row, ChatTransferProgressHelper.Phase.TRANSFERRING, 9_000_000L);
        draw(row, ChatTransferProgressHelper.Phase.COMPLETE, m.filesize);
        assertEquals(0, said().size());
    }

    @Test
    public void one_that_comes_while_its_chat_is_away_is_not_said_and_one_still_coming_when_it_is_back_is()
    {
        draw(row, ChatTransferProgressHelper.Phase.TRANSFERRING, 9_000_000L);
        box(row).performClick();
        TheirVideosAskedFor.away();
        draw(row, ChatTransferProgressHelper.Phase.COMPLETE, m.filesize);
        assertEquals("all here while the chat was away", 0, said().size());

        m.id = nextId++;
        draw(row, ChatTransferProgressHelper.Phase.TRANSFERRING, 9_000_000L);
        box(row).performClick();
        TheirVideosAskedFor.away();
        draw(row, ChatTransferProgressHelper.Phase.TRANSFERRING, 30_000_000L);
        draw(row, ChatTransferProgressHelper.Phase.COMPLETE, m.filesize);
        assertEquals("the chat came back while it came", List.of(WORDS), said());
    }

    @Test
    public void one_all_here_while_its_row_is_off_the_screen_is_not_said_and_one_whose_row_came_back_is()
    {
        draw(row, ChatTransferProgressHelper.Phase.TRANSFERRING, 9_000_000L);
        box(row).performClick();
        leave(row);
        draw(row, ChatTransferProgressHelper.Phase.COMPLETE, m.filesize);
        join(row);
        draw(row, ChatTransferProgressHelper.Phase.COMPLETE, m.filesize);
        assertEquals("all here while its row was off the screen", 0, said().size());

        m.id = nextId++;
        draw(row, ChatTransferProgressHelper.Phase.TRANSFERRING, 9_000_000L);
        box(row).performClick();
        leave(row);
        join(row);
        draw(row, ChatTransferProgressHelper.Phase.TRANSFERRING, 30_000_000L);
        draw(row, ChatTransferProgressHelper.Phase.COMPLETE, m.filesize);
        assertEquals("its row came back while it came", List.of(WORDS), said());
    }

    @Test
    public void a_row_drawn_before_it_joins_the_window_says_it_once_it_stands_on_the_screen()
    {
        // A person's file changes its row as it ends: the new one is drawn before it joins the window.
        draw(row, ChatTransferProgressHelper.Phase.TRANSFERRING, 9_000_000L);
        box(row).performClick();
        final FrameLayout next = newRow();
        draw(next, ChatTransferProgressHelper.Phase.COMPLETE, m.filesize);
        assertEquals("not yet on the screen", 0, said().size());
        screen.get().setContentView(next);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(List.of(WORDS), said());
    }

    @Test
    public void one_all_here_under_something_over_the_chat_is_not_said()
    {
        draw(row, ChatTransferProgressHelper.Phase.TRANSFERRING, 9_000_000L);
        box(row).performClick();
        screen.windowFocusChanged(false);
        draw(row, ChatTransferProgressHelper.Phase.COMPLETE, m.filesize);
        assertEquals(0, said().size());
    }

    @Test
    public void a_row_hidden_or_out_of_view_says_nothing()
    {
        draw(row, ChatTransferProgressHelper.Phase.TRANSFERRING, 9_000_000L);
        box(row).performClick();
        row.setVisibility(View.INVISIBLE);
        draw(row, ChatTransferProgressHelper.Phase.COMPLETE, m.filesize);
        assertEquals("hidden", 0, said().size());

        m.id = nextId++;
        row.setVisibility(View.VISIBLE);
        draw(row, ChatTransferProgressHelper.Phase.TRANSFERRING, 9_000_000L);
        box(row).performClick();
        row.setTranslationY(10_000f);
        draw(row, ChatTransferProgressHelper.Phase.COMPLETE, m.filesize);
        assertEquals("out of view", 0, said().size());
    }

    @Test
    public void a_chat_back_under_something_stays_away_until_its_row_is_drawn_on_the_screen()
    {
        draw(row, ChatTransferProgressHelper.Phase.TRANSFERRING, 9_000_000L);
        box(row).performClick();
        TheirVideosAskedFor.away();
        screen.windowFocusChanged(false);
        draw(row, ChatTransferProgressHelper.Phase.TRANSFERRING, 30_000_000L);
        screen.windowFocusChanged(true);
        draw(row, ChatTransferProgressHelper.Phase.COMPLETE, m.filesize);
        assertEquals(0, said().size());
    }

    @Test
    public void a_row_drawn_for_another_message_before_it_joins_the_window_says_nothing_of_the_first()
    {
        draw(row, ChatTransferProgressHelper.Phase.TRANSFERRING, 9_000_000L);
        box(row).performClick();
        final FrameLayout next = newRow();
        draw(next, ChatTransferProgressHelper.Phase.COMPLETE, m.filesize);
        m.id = nextId++;
        draw(next, ChatTransferProgressHelper.Phase.TRANSFERRING, 9_000_000L);
        screen.get().setContentView(next);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, said().size());
    }

    @Test
    public void one_that_stopped_is_asked_for_no_more()
    {
        draw(row, ChatTransferProgressHelper.Phase.TRANSFERRING, 9_000_000L);
        box(row).performClick();
        MainActivity.PREF__attachment_download_mode = 2;
        draw(row, ChatTransferProgressHelper.Phase.FAILED, 9_000_000L);
        draw(row, ChatTransferProgressHelper.Phase.COMPLETE, m.filesize);
        assertEquals(0, said().size());
    }

    @Test
    public void a_tap_that_asks_does_its_action_and_the_keys_of_a_person_and_a_member_differ()
    {
        final int[] done = {0};
        TheirVideosAskedFor.asking(TheirVideosAskedFor.keyOf(false, 77L), view -> done[0]++).onClick(row);
        assertEquals(1, done[0]);
        TheirVideosAskedFor.drawn(row, TheirVideosAskedFor.keyOf(false, 77L), AirFileEntry.State.DONE);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(List.of(WORDS), said());
        assertNotEquals(TheirVideosAskedFor.keyOf(true, 77L), TheirVideosAskedFor.keyOf(false, 77L));
    }

    @Test
    public void accept_and_download_again_ask_and_a_chat_that_goes_away_says_so()
    {
        final String entry = bare(read(JAVA + "AirFileEntry.java"));
        // Accept (not Show in Khandaq Community) and Download again of a video before its bytes, on its row and on its
        // box; a tap on its box on its way asks for it alone.
        assertInOrder(entry, "?beforeBytes(e.fileName):null;if(e.before==LargeFileRules.TheirFileKind.VIDEO){"
                             + "finalStringasked=TheirVideosAskedFor.keyOf(e.group,e.rowId);if(e.accept!=null&&"
                             + "!e.community){e.accept=TheirVideosAskedFor.asking(asked,e.accept);}if(e.retry!=null){"
                             + "e.retry=TheirVideosAskedFor.asking(asked,e.retry);}}",
                      "if(v.preview!=null&&e.before!=null){showBefore(context,v,e);}",
                      "action(v.accept,e.accept,", "action(v.retry,e.retry,");
        assertTrue(bare(body(read(JAVA + "AirFileEntry.java"), "private static View.OnClickListener asksAlone("))
                           .contains("return(e.before==LargeFileRules.TheirFileKind.VIDEO&&e.state!=State.FAILED)"
                                     + "?TheirVideosAskedFor.asking(TheirVideosAskedFor.keyOf(e.group,e.rowId),null)"
                                     + ":null;"));
        assertTrue(entry.contains("TheirVideosAskedFor.drawn(v.root,(!e.outgoing&&e.video)?TheirVideosAskedFor.keyOf("
                                  + "e.group,e.rowId):null,e.state);"));
        for (final String chat : new String[]{"MessageListFragment.java", "GroupMessageListFragment.java"})
        {
            assertTrue(chat, bare(body(read(JAVA + chat), "public void onPause()")).contains(
                    "TheirVideosAskedFor.away();"));
        }
    }

    @Test
    public void the_words_are_in_every_language_of_the_app()
    {
        assertTrue(read(RES + "values/strings_air_files.xml").contains(
                "<string name=\"air_file_video_downloaded\">" + WORDS + "</string>"));
        // Russian, Arabic and Chinese are written by hand; the others from the translation memory, as iOS's.
        for (final Map.Entry<String, String> hand : Map.of("values-ru", "Видео загружено", "values-ar",
                "تم تنزيل الفيديو", "values-zh-rCN", "视频已下载").entrySet())
        {
            assertTrue(hand.getKey(), read(RES + hand.getKey() + "/strings_air_files.xml").contains(
                    "<string name=\"air_file_video_downloaded\">" + hand.getValue() + "</string>"));
        }
        int languages = 0;
        final File res = new File(new File(RES).isDirectory() ? RES : "app/" + RES);
        for (final File values : res.listFiles())
        {
            final File strings = new File(values, "strings_air_files.xml");
            if (values.getName().startsWith("values") && strings.isFile())
            {
                languages++;
                assertTrue(values.getName(), read(RES + values.getName() + "/strings_air_files.xml").contains(
                        "<string name=\"air_file_video_downloaded\">"));
            }
        }
        assertEquals(37, languages);
    }

    /** The entry of the member's video drawn in {@code where}, as the transfer helper reads it. */
    private void draw(final View where, final ChatTransferProgressHelper.Phase phase, final long done)
    {
        AirFileEntry.applyGroupState(context, where, m, false, new ChatTransferProgressHelper.Snapshot(
                phase, done, m.filesize, (int) (100 * done / m.filesize), 0f, false, true));
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** What TalkBack was given to announce, in order. */
    private List<String> said()
    {
        final List<String> words = new ArrayList<>();
        for (final AccessibilityEvent event : shadowOf(accessibility).getSentAccessibilityEvents())
        {
            if (event.getEventType() == AccessibilityEvent.TYPE_ANNOUNCEMENT)
            {
                words.add(String.valueOf(event.getText().get(0)));
            }
        }
        return words;
    }

    /** The row scrolls off: it leaves its window. */
    private void leave(final FrameLayout where)
    {
        ((ViewGroup) where.getParent()).removeView(where);
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** The row scrolls back. */
    private void join(final FrameLayout where)
    {
        screen.get().setContentView(where);
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static View box(final View where)
    {
        return where.findViewById(R.id.ft_preview_image);
    }

    /** The row of a file of theirs: its box, and the buttons of its row. */
    private FrameLayout newRow()
    {
        final FrameLayout root = new FrameLayout(context);
        final LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setId(R.id.air_file_body);
        final LinearLayout container = new LinearLayout(context);
        container.setId(R.id.ft_preview_container);
        final android.widget.ImageView preview = new android.widget.ImageView(context);
        preview.setId(R.id.ft_preview_image);
        container.addView(preview, new LinearLayout.LayoutParams(200, 200));
        body.addView(container);
        final LinearLayout actions = new LinearLayout(context);
        actions.setId(R.id.air_file_actions);
        action(actions, R.id.air_file_accept, R.drawable.air_file_action_primary);
        action(actions, R.id.air_file_retry, R.drawable.air_file_action_quiet);
        action(actions, R.id.air_file_decline, R.drawable.air_file_action_quiet);
        action(actions, R.id.air_file_cancel, R.drawable.air_file_action_quiet);
        body.addView(actions);
        root.addView(body);
        return root;
    }

    /** A button of the row, its pill marked as drawn: its ground is not in the resources of these JVM tests. */
    private void action(final LinearLayout actions, final int id, final int ground)
    {
        final TextView view = new TextView(context);
        view.setId(id);
        view.setTag(R.id.air_file_actions, ground);
        actions.addView(view);
    }
}
