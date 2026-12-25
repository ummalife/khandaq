package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.ImageButton;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (accessibility A-02, docs/MEDIA-BOX.md section 7): a photo or a video alone in its bubble opens by every way
 * in. A finger keeps its gestures; TalkBack's double tap and its double tap and hold (the click and the long click of
 * the picture's node), Switch Access (the click) and a keyboard (Enter, Space or the middle of a D-pad, held for the
 * long press) come through the picture's own click and long click; the picture is a button named by its kind. Unit
 * tests run without the app's resources, so the row and its picture are the framework's views in the shape of the
 * layouts (an ImageButton in the row's container), and the rows' wiring is checked in their source.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MediaTapTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String LAYOUT = "src/main/res/layout/";
    private static final String PHOTO = "context.getString(R.string.media_label_photo));";
    private static final String VIDEO = "context.getString(R.string.media_label_video));";

    @Rule
    public final Screens screens = new Screens();

    private Activity activity;
    private ViewGroup row;
    private ImageButton picture;
    private int opened;
    private int chosen;
    private int selected;
    private boolean selecting;

    @Before
    public void setUp()
    {
        activity = screens.build(Activity.class).setup().get();
        row = new FrameLayout(activity);
        row.setOnClickListener(v -> chosen++);
        row.setOnLongClickListener(v -> {
            selected++;
            return true;
        });
        picture = new ImageButton(activity);
        // MediaTap.set rings a picture with no foreground (MediaTap.ring) from the app's resources, which these tests
        // have not got; a foreground the picture has stays, and the ring itself is tested on its own (focusRing).
        picture.setForeground(new ColorDrawable(Color.TRANSPARENT));
        row.addView(picture, new FrameLayout.LayoutParams(300, 225));
        activity.setContentView(row);
        idle();
    }

    @After
    public void tearDown()
    {
        MainActivity.selected_messages.clear();
        MainActivity.selected_group_messages.clear();
    }

    private MediaTap taps()
    {
        return new MediaTap(activity, () -> selecting, () -> opened++, row);
    }

    private static void idle()
    {
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static void idleFor(final long ms)
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }

    private static long longPress()
    {
        return ViewConfiguration.getLongPressTimeout() + 100L;
    }

    /** A finger down on the picture and up again after {@code heldMs}, then whatever that posted. */
    private void finger(final long heldMs)
    {
        final long down = SystemClock.uptimeMillis();
        final MotionEvent press = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, 40f, 40f, 0);
        picture.dispatchTouchEvent(press);
        press.recycle();
        if (heldMs > 0L)
        {
            idleFor(heldMs);
        }
        final MotionEvent lift = MotionEvent.obtain(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, 40f, 40f,
                                                    0);
        picture.dispatchTouchEvent(lift);
        lift.recycle();
        idle();
    }

    /** A key pressed on whatever has the window's focus, held {@code heldMs}, then whatever that posted. */
    private void key(final int keyCode, final long heldMs)
    {
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
        if (heldMs > 0L)
        {
            idleFor(heldMs);
        }
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
        idle();
    }

    private boolean act(final int action)
    {
        final boolean done = picture.performAccessibilityAction(action, null);
        idle();
        return done;
    }

    // ---- every way in ----

    @Test
    public void a_screen_reader_switch_access_and_a_keyboard_open_it()
    {
        MediaTap.set(picture, taps(), "Photo");
        // TalkBack's double tap and Switch Access's select are the node's click.
        assertTrue(act(AccessibilityNodeInfo.ACTION_CLICK));
        assertEquals(1, opened);
        assertTrue(picture.requestFocus());
        key(KeyEvent.KEYCODE_ENTER, 0L);
        key(KeyEvent.KEYCODE_SPACE, 0L);
        key(KeyEvent.KEYCODE_DPAD_CENTER, 0L);
        assertEquals(4, opened);
        assertEquals(0, chosen);
        assertEquals(0, selected);
    }

    @Test
    public void a_finger_tap_opens_it_once()
    {
        MediaTap.set(picture, taps(), "Photo");
        finger(0L);
        assertEquals("the picture's own click must not open it a second time", 1, opened);
        assertEquals(0, chosen);
        assertEquals(0, selected);
    }

    @Test
    public void a_long_press_of_a_finger_of_a_screen_reader_and_of_a_key_selects_its_message()
    {
        MediaTap.set(picture, taps(), "Photo");
        finger(longPress());
        assertEquals(1, selected);
        // TalkBack's double tap and hold is the node's long click.
        assertTrue(act(AccessibilityNodeInfo.ACTION_LONG_CLICK));
        assertEquals(2, selected);
        assertTrue(picture.requestFocus());
        key(KeyEvent.KEYCODE_ENTER, longPress());
        assertEquals(3, selected);
        assertEquals("a long press opens nothing", 0, opened);
        assertEquals(0, chosen);
    }

    @Test
    public void while_messages_are_chosen_every_way_in_chooses_its_message()
    {
        selecting = true;
        MediaTap.set(picture, taps(), "Photo");
        assertTrue(act(AccessibilityNodeInfo.ACTION_CLICK));
        assertTrue(picture.requestFocus());
        key(KeyEvent.KEYCODE_ENTER, 0L);
        finger(0L);
        assertEquals(3, chosen);
        assertEquals(0, opened);
    }

    @Test
    public void it_is_a_button_named_by_its_kind_that_clicks_and_long_clicks()
    {
        MediaTap.set(picture, taps(), "Video");
        final AccessibilityNodeInfo node = picture.createAccessibilityNodeInfo();
        assertEquals("Video", String.valueOf(node.getContentDescription()));
        assertEquals(ImageButton.class.getName(), String.valueOf(node.getClassName()));
        assertTrue(node.isClickable());
        assertTrue(node.isLongClickable());
        assertTrue(node.isFocusable());
        assertTrue(node.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK));
        assertTrue(node.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK));
    }

    // ---- where the focus is ----

    @Test
    public void the_focus_ring_shows_where_the_focus_is_and_nothing_else()
    {
        final Drawable ring = MediaTap.focusRing(6, 0xff2266cc, 36f);
        assertTrue(ring instanceof StateListDrawable);
        assertNull("nothing at rest", ring.getCurrent());
        ring.setState(new int[]{android.R.attr.state_pressed});
        assertNull("nothing under a finger", ring.getCurrent());
        ring.setState(new int[]{android.R.attr.state_focused});
        final GradientDrawable focused = (GradientDrawable) ring.getCurrent();
        assertEquals(6, shadowOf(focused).getStrokeWidth());
        assertEquals(0xff2266cc, shadowOf(focused).getStrokeColor());
        assertEquals(36f, focused.getCornerRadius(), 0f);
        assertNull("no fill over the picture", focused.getColor());
    }

    @Test
    public void a_foreground_the_picture_has_stays()
    {
        final Drawable own = picture.getForeground();
        MediaTap.set(picture, taps(), "Photo");
        MediaTap.ring(picture);
        assertSame(own, picture.getForeground());
    }

    @Test
    public void every_picture_that_is_a_button_shows_its_focus_in_its_corners_by_the_kit()
    {
        final String code = read(JAVA + "MediaTap.java");
        assertInOrder(bare(body(code, "static void set(")), "if(taps==null){", "return;}", "ring(picture);",
                      "picture.setOnClickListener(");
        assertInOrder(bare(body(code, "static void ring(")),
                      "if((picture==null)||(picture.getForeground()!=null)){return;}",
                      "picture.setForeground(focusRing(res.getDimensionPixelSize(R.dimen.kq_stroke_focus),"
                      + "AirUi.color(picture.getContext(),R.color.kq_focus),"
                      + "TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP,AirBubbleLayout.PICTURE_RADIUS_DP,"
                      + "res.getDisplayMetrics())));");
        // The box before its bytes is a button too.
        assertInOrder(bare(body(read(JAVA + "AirFileEntry.java"), "private static void showBefore(")),
                      "preview.setClickable(first!=null);", "MediaTap.ring(preview);");
    }

    // ---- a recycled row ----

    @Test
    public void a_recycled_picture_opens_the_message_it_shows_now()
    {
        final int[] other = {0};
        MediaTap.set(picture, taps(), "Photo");
        MediaTap.set(picture, new MediaTap(activity, () -> selecting, () -> other[0]++, row), "Video");
        assertTrue(act(AccessibilityNodeInfo.ACTION_CLICK));
        finger(0L);
        assertEquals(0, opened);
        assertEquals(2, other[0]);
        assertEquals("Video", String.valueOf(picture.getContentDescription()));
    }

    @Test
    public void taken_off_it_leaves_nothing_of_the_message_before()
    {
        MediaTap.set(picture, taps(), "Photo");
        MediaTap.set(picture, null, null);
        assertNull(picture.getContentDescription());
        assertFalse(picture.isLongClickable());
        assertFalse(act(AccessibilityNodeInfo.ACTION_LONG_CLICK));
        act(AccessibilityNodeInfo.ACTION_CLICK);
        assertTrue(picture.requestFocus());
        key(KeyEvent.KEYCODE_ENTER, 0L);
        finger(0L);
        finger(longPress());
        assertEquals(0, opened);
        assertEquals(0, chosen);
        assertEquals(0, selected);
    }

    @Test
    public void what_the_row_puts_after_taking_it_off_stays_and_takes_every_way_in()
    {
        // The box before its bytes: the row takes MediaTap off, then AirFileEntry.showBefore gives its first action.
        final int[] first = {0};
        MediaTap.set(picture, taps(), "Photo");
        MediaTap.set(picture, null, null);
        picture.setOnClickListener(v -> first[0]++);
        assertTrue(act(AccessibilityNodeInfo.ACTION_CLICK));
        finger(0L);
        assertEquals(2, first[0]);
        assertEquals(0, opened);
    }

    @Test
    public void with_nothing_to_open_or_no_row_it_does_what_it_can()
    {
        MediaTap.set(picture, new MediaTap(activity, () -> true, null, row), "Photo");
        assertTrue(act(AccessibilityNodeInfo.ACTION_CLICK));
        assertEquals("chosen, as there is a row", 1, chosen);
        selecting = true;
        final MediaTap alone = new MediaTap(activity, () -> selecting, () -> opened++, null);
        MediaTap.set(picture, alone, "Photo");
        assertTrue(act(AccessibilityNodeInfo.ACTION_CLICK));
        assertEquals("no row to choose: it opens", 1, opened);
        assertFalse("no row to select", alone.longPress());
        assertEquals(0, selected);
    }

    // ---- the rows' factories ----

    /** The tap of what a factory gave, as the row's picture would take it. */
    private static void tapOf(final View.OnTouchListener touch)
    {
        ((MediaTap) touch).tap();
    }

    @Test
    public void each_kind_of_row_asks_its_own_choice()
    {
        // A person's chat: a picture of a message chooses while messages of the chat are chosen.
        MainActivity.selected_messages.add(5L);
        tapOf(ChatMediaHelper.mediaOpenTouchListener(activity, new Message(), null, row));
        tapOf(ChatMediaHelper.gestureMediaOpenTouchListener(activity, () -> opened++, row));
        assertEquals(2, chosen);
        // A group's picture asks the group's choice.
        MainActivity.selected_messages.clear();
        MainActivity.selected_group_messages.add(7L);
        tapOf(ChatMediaHelper.groupMediaOpenTouchListener(activity, new GroupMessage(), null, row));
        assertEquals(3, chosen);
        // Nothing chosen in a person's chat: ours opens.
        tapOf(ChatMediaHelper.gestureMediaOpenTouchListener(activity, () -> opened++, row));
        assertEquals(1, opened);
        assertEquals(0, selected);
    }

    @Test
    public void the_factories_open_what_they_did_and_choose_as_they_did()
    {
        final String helper = read(JAVA + "ChatMediaHelper.java");
        assertEquals("{returnnewMediaTap(context,()->!MainActivity.selected_messages.isEmpty(),"
                     + "()->openMessageMedia(context,message,exportPath),selectionTarget);}",
                     bare(body(helper, "public static MediaTap mediaOpenTouchListener(")));
        assertEquals("{returnnewMediaTap(context,()->!MainActivity.selected_group_messages.isEmpty(),"
                     + "()->openGroupMessageMedia(context,message,exportPath),selectionTarget);}",
                     bare(body(helper, "public static MediaTap groupMediaOpenTouchListener(")));
        assertEquals("{returnnewMediaTap(context,()->!MainActivity.selected_messages.isEmpty(),openAction,"
                     + "selectionTarget);}",
                     bare(body(helper, "public static MediaTap gestureMediaOpenTouchListener(")));
    }

    // ---- the rows ----

    private static File[] sources()
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File[] files = new File(root + JAVA).listFiles((dir, name) -> name.endsWith(".java"));
            if (files != null && files.length > 0)
            {
                return files;
            }
        }
        throw new AssertionError("no sources under " + JAVA);
    }

    @Test
    public void no_row_gives_the_picture_a_touch_alone()
    {
        // A touch listener alone took a finger's tap and left every other way in with nothing to do.
        int rows = 0;
        for (final File file : sources())
        {
            final String code = bare(read(JAVA + file.getName()));
            assertFalse(file.getName(), code.contains("ft_preview_image.setOnTouchListener("));
            if (code.contains("MediaTap.set(ft_preview_image,"))
            {
                rows++;
            }
        }
        assertEquals("the files that set the picture", 6, rows);
        assertTrue(bare(body(read(JAVA + "ChatFileBubbleHelper.java"), "static void hideMediaPreview("))
                           .contains("MediaTap.set(preview,null,null);"));
    }

    @Test
    public void every_row_of_a_photo_or_a_video_sets_it_by_every_way_in_with_its_name()
    {
        final String open = "MediaTap.set(ft_preview_image,mediaOpenTouchListener(context,message2,"
                            + "export_filename_with_path,layout_message_container),";
        assertInOrder(bare(read(JAVA + "MessageListHolder_file_incoming_state_cancel.java")),
                      "if(is_image){", open + PHOTO, "elseif(is_video)", open + VIDEO);

        final String ours = "MediaTap.set(ft_preview_image,ChatMediaHelper.gestureMediaOpenTouchListener(context,"
                            + "()->HelperFiletransfer.open_outgoing_message_file(ft_preview_image.getContext(),message),"
                            + "layout_message_container),";
        assertInOrder(bare(read(JAVA + "MessageListHolder_file_outgoing_state_cancel.java")),
                      "MediaTap.set(ft_preview_image,null,null);if(is_image){", ours + PHOTO, "elseif(is_video)",
                      ours + VIDEO);

        assertInOrder(bare(read(JAVA + "MessageListHolder_file_outgoing_state_resume.java")),
                      "if(is_image){", "finalRunnableopen=()->{",
                      "MediaTap.set(ft_preview_image,ChatMediaHelper.gestureMediaOpenTouchListener(context,open,"
                      + "itemView.findViewById(R.id.layout_message_container))," + PHOTO);

        final String member = "MediaTap.set(ft_preview_image,groupMediaOpenTouchListener(context,message_,null,"
                              + "layout_message_container),";
        assertInOrder(bare(read(JAVA + "GroupMessageListHolder_file_incoming_state_cancel.java")),
                      "if(boxBeforeBytes){", "MediaTap.set(ft_preview_image,null,null);}elseif(needs_manual_download){",
                      member + "ChatMediaHelper.groupMessageMediaDisplayLabel(context,message_));",
                      "elseif(is_image){", member + PHOTO, "elseif(is_video)", member + VIDEO);

        final String group = "MediaTap.set(ft_preview_image,groupMediaOpenTouchListener(context,message,null,"
                             + "layout_message_container),";
        assertInOrder(bare(read(JAVA + "GroupMessageListHolder_file_outgoing_state_cancel.java")),
                      "if(is_image){", group + PHOTO, "elseif(is_video)", group + VIDEO);

        // Ours while it goes (OutgoingMediaWhileSendingTest holds where), and the voice note's row takes it off.
        final String helper = read(JAVA + "HelperFiletransfer.java");
        assertTrue(bare(body(helper, "static boolean bindOutgoingCompactMediaUi(")).contains(
                "MediaTap.set(ft_preview_image,ChatMediaHelper.mediaOpenTouchListener(context,message,null,"
                + "itemView.findViewById(R.id.layout_message_container)),"
                + "context.getString(isVideo?R.string.media_label_video:R.string.media_label_photo));"));
        assertTrue(bare(body(helper, "static void bindOutgoingCompactAudioUi(")).contains(
                "ft_preview_image.setVisibility(View.GONE);MediaTap.set(ft_preview_image,null,null);"));
    }

    @Test
    public void the_box_before_its_bytes_is_said_by_its_kind_after_its_first_action()
    {
        assertInOrder(bare(body(read(JAVA + "AirFileEntry.java"), "private static void showBefore(")),
                      "preview.setOnClickListener(first);", "preview.setClickable(first!=null);",
                      "preview.setContentDescription(context.getString(e.before==LargeFileRules.TheirFileKind.VIDEO"
                      + "?R.string.media_label_video:R.string.media_label_photo));");
    }

    @Test
    public void the_picture_is_an_image_button_in_every_layout_of_a_file()
    {
        // What the views above stand for: a button TalkBack says as one, clickable and focusable by itself.
        final Pattern button = Pattern.compile("<ImageButton\\s+android:id=\"@\\+id/ft_preview_image\"");
        for (final String layout : new String[]{"message_list_ft_incoming", "message_list_ft_incoming_compact",
                                                "message_list_ft_outgoing", "message_list_ft_outgoing_compact",
                                                "message_group_list_ft_incoming",
                                                "message_group_list_ft_incoming_compact"})
        {
            final Matcher found = button.matcher(read(LAYOUT + layout + ".xml"));
            assertTrue(layout, found.find());
        }
    }
}
