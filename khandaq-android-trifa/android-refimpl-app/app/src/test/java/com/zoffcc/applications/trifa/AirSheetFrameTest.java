package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.view.NestedScrollingParent3;
import androidx.core.view.NestedScrollingParentHelper;
import androidx.core.view.ViewCompat;
import androidx.core.widget.NestedScrollView;
import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 38): a sheet from below scrolls its words and keeps its verbs in reach (AirSheet.Frame). A person with
 * a large font wrote that the window of Check for updates did not fit the screen and did not scroll; on the emulator,
 * at font 2.0 the window showed its title and the start of its notes, with Update and Later below the screen, and on
 * a phone on its side it lost them at 1.0 already. The frames here are laid out in the room the sheet had on that
 * emulator (1080x2340 at 2.75: 393x777 dp upright, 640x345 dp on its side, the sheet's widest), the sizes of the
 * kit's type and buttons in dp at 1 px each, the text at Android 13's font scales.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AirSheetFrameTest
{
    private static final int UPRIGHT_WIDTH = 393;
    private static final int UPRIGHT_ROOM = 777;
    private static final int SIDE_WIDTH = 640;
    private static final int SIDE_ROOM = 345;

    /** The English notes of 0.2.119 as khandaq.org's manifest gives them. */
    private static final String NOTES = "New in Settings, Privacy: Who sees that I'm online, with Everyone, My "
            + "contacts or Nobody. For now it works between Khandaq for Android apps only, and it is mutual. The chat "
            + "list no longer jumps as people come online. You can play a video before sending it, and a video that "
            + "starts on a blank frame shows its picture. A tap on a photo or a video still coming no longer cancels "
            + "it. A PIN typed on a keyboard no longer loses its first digit. Plugging in the charger no longer shows "
            + "a message.";

    @Test
    public void the_update_window_keeps_update_and_later_in_sight_at_each_font_upright_and_on_its_side()
    {
        for (final float font : new float[]{1f, 1.3f, 2f})
        {
            for (final int[] room : new int[][]{{UPRIGHT_WIDTH, UPRIGHT_ROOM}, {SIDE_WIDTH, SIDE_ROOM}})
            {
                final String where = "font " + font + " in " + room[0] + "x" + room[1];
                final UpdateWindow window = new UpdateWindow(context(font));
                lay(window.frame, room[0], room[1]);
                assertTrue(where, window.frame.getHeight() <= room[1]);
                assertFalse(where + ": two verbs do not fold the sheet", window.frame.folded());
                assertTrue(where + ": Update", whole(window.frame, window.update));
                assertTrue(where + ": Later", whole(window.frame, window.later));
                // The notes scroll to their end, More at khandaq.org with them; the verbs stay.
                toEnd(window.frame.body);
                assertTrue(where + ": More", whole(window.frame, window.more));
                assertTrue(where + ": Update after the scroll", whole(window.frame, window.update));
                assertTrue(where + ": Later after the scroll", whole(window.frame, window.later));
            }
        }
    }

    @Test
    public void at_the_largest_font_the_notes_scroll_and_the_keyboard_stops_on_them()
    {
        final UpdateWindow window = new UpdateWindow(context(2f));
        lay(window.frame, UPRIGHT_WIDTH, UPRIGHT_ROOM);
        assertFalse(whole(window.frame, window.more));
        assertTrue(window.frame.body.canScrollVertically(1));
        assertFalse("the frame itself has nothing to scroll", window.frame.canScrollVertically(1));
        assertTrue(window.frame.body.isFocusable());
        // Tab stops on the body itself, before More at khandaq.org in it and the verbs; on the emulator it went from
        // verb to verb and to More, and the notes between went by unread.
        final List<View> stops = tabStops(window.frame);
        assertEquals(Arrays.asList(window.frame.body, window.more, window.update, window.later), stops);
        // At 1.0 the window fits: nothing scrolls, and Tab goes from button to button as before.
        final UpdateWindow small = new UpdateWindow(context(1f));
        lay(small.frame, UPRIGHT_WIDTH, UPRIGHT_ROOM);
        assertTrue(small.frame.getHeight() < UPRIGHT_ROOM);
        assertFalse(small.frame.body.canScrollVertically(1));
        assertFalse(small.frame.body.isFocusable());
        assertFalse(small.frame.isFocusable());
        assertEquals(Arrays.asList(small.more, small.update, small.later), tabStops(small.frame));
    }

    /** Where Tab stops in a frame with a keyboard (not in touch mode), in the order the frame gives them. */
    private static List<View> tabStops(final AirSheet.Frame frame)
    {
        final ArrayList<View> stops = new ArrayList<>();
        frame.addFocusables(stops, View.FOCUS_FORWARD, View.FOCUSABLES_ALL);
        return stops;
    }

    /**
     * The sheet of Open without the PIN on a phone on its side at 2.0 (PinActivity): its four verbs take more than half
     * the room, so the whole sheet scrolls; on the emulator two of them were out of reach.
     */
    @Test
    public void four_verbs_on_a_phone_on_its_side_fold_the_sheet_and_each_is_in_reach()
    {
        final Context context = context(2f);
        final AirSheet.Frame frame = frame(context);
        final TextView title = add(frame.top, text(context, "Open without the PIN", "kq_text_heading"), 0);
        add(frame.top, text(context, "Open it with the recovery key or the profile's password, if it has one. Then "
                                     + "choose a new PIN.", "kq_text_body"), 8);
        final TextView[] verbs = {
                add(frame.foot, button(context, "Recovery key"), 24),
                add(frame.foot, button(context, "Profile password"), 12),
                add(frame.foot, button(context, "Erase everything"), 12),
                add(frame.foot, button(context, "Cancel"), 12)};
        lay(frame, SIDE_WIDTH, SIDE_ROOM);
        assertTrue(frame.folded());
        assertEquals(SIDE_ROOM, frame.getHeight());
        assertTrue(frame.canScrollVertically(1));
        assertFalse("the body scrolls with the frame, not on its own", frame.body.canScrollVertically(1));
        assertTrue(whole(frame, title));
        for (final TextView verb : verbs)
        {
            frame.scrollTo(0, 0);
            frame.scrollTo(0, Math.max(0, top(frame, verb) + verb.getHeight() - frame.getHeight()));
            assertTrue(verb.getText().toString(), whole(frame, verb));
        }
        // Upright the same sheet fits as it stood.
        final AirSheet.Frame upright = frame(context);
        add(upright.top, text(context, "Open without the PIN", "kq_text_heading"), 0);
        for (int i = 0; i < 4; i++)
        {
            add(upright.foot, button(context, "Verb " + i), 12);
        }
        lay(upright, UPRIGHT_WIDTH, UPRIGHT_ROOM);
        assertFalse(upright.folded());
        assertFalse(upright.canScrollVertically(1));
    }

    /**
     * A list of a sheet's own in its body (GroupMemberActions puts its choices in a NestedScrollView that takes the
     * rest of the column, AirReactionWho its people): it scrolls with the body, and Cancel stays.
     */
    @Test
    public void a_list_of_the_sheet_s_own_scrolls_with_the_body_and_cancel_stays()
    {
        final Context context = context(2f);
        final AirSheet.Frame frame = frame(context);
        add(frame.top, text(context, "A member", "kq_text_heading"), 0);
        final LinearLayout plate = new LinearLayout(context);
        plate.setOrientation(LinearLayout.VERTICAL);
        TextView last = null;
        for (int i = 0; i < 12; i++)
        {
            last = button(context, "Choice " + i);
            plate.addView(last, AirScreenKit.matchWidth());
        }
        final NestedScrollView own = new NestedScrollView(context);
        own.addView(plate);
        final View added = add(frame.top, own, 12);
        final LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) added.getLayoutParams();
        params.height = 0;
        params.weight = 1f;
        added.setLayoutParams(params);
        final TextView cancel = add(frame.foot, button(context, "Cancel"), 12);
        lay(frame, SIDE_WIDTH, SIDE_ROOM);
        assertFalse(frame.folded());
        assertTrue(whole(frame, cancel));
        toEnd(frame.body);
        assertTrue(whole(frame, last));
        assertTrue(whole(frame, cancel));
        assertSame("the sheet follows the body, not the list in it", frame.body, scrollFollowed(frame));
    }

    /**
     * BottomSheetBehavior follows one nested scroll, the first view with nested scrolling on, depth first
     * (findScrollingChild in material 1.13.0): the body while the frame is unfolded, the frame once it folds. Unfolded
     * the frame takes no drag and lets the body's nested scroll by to the behavior, so the body scrolls under the
     * finger and a drag down takes the sheet down only from the body's top.
     */
    @Test
    public void the_sheet_follows_the_body_unfolded_and_the_frame_folded()
    {
        final UpdateWindow window = new UpdateWindow(context(2f));
        final AirSheet.Frame frame = window.frame;
        lay(frame, UPRIGHT_WIDTH, UPRIGHT_ROOM);
        assertFalse(frame.folded());
        assertSame(frame.body, scrollFollowed(frame));
        assertFalse(frame.onStartNestedScroll(frame.column, frame.body, ViewCompat.SCROLL_AXIS_VERTICAL,
                                              ViewCompat.TYPE_TOUCH));
        assertFalse(frame.onInterceptTouchEvent(touch(MotionEvent.ACTION_DOWN, 20)));
        assertFalse(frame.onInterceptTouchEvent(touch(MotionEvent.ACTION_MOVE, 220)));
        assertFalse(frame.onTouchEvent(touch(MotionEvent.ACTION_DOWN, 20)));

        final Context context = context(2f);
        final AirSheet.Frame folded = frame(context);
        add(folded.top, text(context, "Open without the PIN", "kq_text_heading"), 0);
        for (int i = 0; i < 4; i++)
        {
            add(folded.foot, button(context, "Verb " + i), 12);
        }
        lay(folded, SIDE_WIDTH, SIDE_ROOM);
        assertTrue(folded.folded());
        assertSame(folded, scrollFollowed(folded));
        assertTrue(folded.onStartNestedScroll(folded.column, folded.body, ViewCompat.SCROLL_AXIS_VERTICAL,
                                              ViewCompat.TYPE_TOUCH));
        assertFalse(folded.onInterceptTouchEvent(touch(MotionEvent.ACTION_DOWN, 20)));
        assertTrue("a drag scrolls the folded frame",
                   folded.onInterceptTouchEvent(touch(MotionEvent.ACTION_MOVE, 220)));
        assertFalse(folded.body.isFocusable());
    }

    /**
     * A list of the sheet's own in a sheet that fits (Forward's chats in a list of a fixed height): a drag down on it
     * scrolls it back, and takes the sheet down only from the list's top, as before the body was there.
     */
    @Test
    public void a_drag_down_on_a_list_in_the_sheet_scrolls_it_back_before_the_sheet_goes()
    {
        final Context context = context(1f);
        final AirSheet.Frame frame = frame(context);
        add(frame.top, text(context, "Forward", "kq_text_heading"), 0);
        final LinearLayout chats = new LinearLayout(context);
        chats.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < 20; i++)
        {
            chats.addView(button(context, "Chat " + i), AirScreenKit.matchWidth());
        }
        final NestedScrollView list = new NestedScrollView(context);
        list.addView(chats);
        add(frame.top, list, 12).getLayoutParams().height = 300;
        add(frame.foot, button(context, "Cancel"), 12);
        final Sheet sheet = Sheet.over(frame, UPRIGHT_WIDTH, UPRIGHT_ROOM);
        assertFalse(frame.folded());
        assertFalse("the sheet fits", frame.body.canScrollVertically(1));
        toEnd(list);
        final int scrolled = list.getScrollY();
        assertTrue(scrolled > 200);
        final int y = top(frame, list) + 150;
        drag(sheet, y, y + 120);
        assertEquals("the list went back by the drag past the touch slop", scrolled - past(context, 120),
                     list.getScrollY());
        assertEquals("the sheet stayed", 0, sheet.down);
        drag(sheet, y, y + scrolled + 100);
        assertEquals(0, list.getScrollY());
        assertTrue("from the list's top the sheet goes down", sheet.down > 0);
    }

    /** Main's check of the second way: a drag on the words scrolls them; the sheet goes down from their top only. */
    @Test
    public void a_drag_on_the_words_scrolls_them_and_takes_the_sheet_down_from_their_top_only()
    {
        final UpdateWindow window = new UpdateWindow(context(2f));
        final AirSheet.Frame frame = window.frame;
        final Sheet sheet = Sheet.over(frame, UPRIGHT_WIDTH, UPRIGHT_ROOM);
        assertFalse(frame.folded());
        final int y = top(frame, frame.body) + frame.body.getHeight() / 2;
        drag(sheet, y, y - 120);
        assertEquals("up: the words scroll", past(frame.getContext(), 120), frame.body.getScrollY());
        assertEquals(0, frame.getScrollY());
        toEnd(frame.body);
        final int scrolled = frame.body.getScrollY();
        drag(sheet, y, y + 120);
        assertEquals("down: they scroll back", scrolled - past(frame.getContext(), 120), frame.body.getScrollY());
        assertEquals("the sheet stayed", 0, sheet.down);
        drag(sheet, y, y + scrolled + 100);
        assertEquals(0, frame.body.getScrollY());
        assertTrue("from their top the sheet goes down", sheet.down > 0);
        assertTrue(whole(frame, window.update));
        assertTrue(whole(frame, window.later));
    }

    /** The third way: the whole sheet scrolls back under a drag down, then goes down. */
    @Test
    public void folded_the_whole_sheet_scrolls_back_before_it_goes_down()
    {
        final Context context = context(2f);
        final AirSheet.Frame frame = frame(context);
        add(frame.top, text(context, "Open without the PIN", "kq_text_heading"), 0);
        add(frame.top, text(context, "Open it with the recovery key or the profile's password, if it has one. Then "
                                     + "choose a new PIN.", "kq_text_body"), 8);
        for (int i = 0; i < 4; i++)
        {
            add(frame.foot, button(context, "Verb " + i), 12);
        }
        final Sheet sheet = Sheet.over(frame, SIDE_WIDTH, SIDE_ROOM);
        assertTrue(frame.folded());
        toEnd(frame);
        final int scrolled = frame.getScrollY();
        assertTrue("more to scroll than a drag takes back: " + scrolled, scrolled > past(context, 120));
        for (final int y : new int[]{20, frame.getHeight() / 2, frame.getHeight() - 20})
        {
            frame.scrollTo(0, scrolled);
            sheet.down = 0;
            drag(sheet, y, y + 120);
            assertEquals("from " + y, scrolled - past(context, 120), frame.getScrollY());
            assertEquals("from " + y, 0, sheet.down);
        }
        final int y = frame.getHeight() / 2;
        drag(sheet, y, y + scrolled + 100);
        assertEquals(0, frame.getScrollY());
        assertTrue(sheet.down > 0);
    }

    /** A sheet without verbs (AirReactionWho, AirEditHistory): its body takes the room and scrolls, nothing folds. */
    @Test
    public void a_sheet_without_verbs_scrolls_its_body()
    {
        final Context context = context(2f);
        final AirSheet.Frame frame = frame(context);
        add(frame.top, text(context, "Reactions", "kq_text_heading"), 0);
        TextView last = null;
        for (int i = 0; i < 12; i++)
        {
            last = add(frame.top, text(context, "Person " + i, "kq_text_body"), 8);
        }
        lay(frame, SIDE_WIDTH, SIDE_ROOM);
        assertFalse(frame.folded());
        assertEquals(0, frame.foot.getHeight());
        assertTrue(frame.getHeight() <= SIDE_ROOM);
        toEnd(frame.body);
        assertTrue(whole(frame, last));
    }

    // ---- a row kept whole in sight over the keyboard (AirSheet.keepInSight) ----

    /** The room the sheet of Encrypted backup keeps upright with the keyboard up, from a small phone to a tall one. */
    private static final int[] KEYBOARD_ROOMS = {360, 400, 440, 480, 520};

    /**
     * The owner (27.12.2026): in the sheet of Encrypted backup, with the keyboard up, Include files showed only its top
     * edge. Over the keyboard it now shows whole with the field that has the focus, and again as the focus goes on to
     * the repeated password; where the two cannot show together, the field comes first, at the top of the body.
     */
    @Test
    public void include_files_shows_whole_over_the_keyboard_with_the_field_at_each_font()
    {
        for (final float font : new float[]{1f, 1.3f, 2f})
        {
            for (final int room : KEYBOARD_ROOMS)
            {
                final String where = "font " + font + " in " + UPRIGHT_WIDTH + "x" + room;
                final BackupSheet sheet = new BackupSheet(context(font));
                sheet.frame.keepInSight(sheet.files);
                lay(sheet.frame, UPRIGHT_WIDTH, UPRIGHT_ROOM);
                // The sheet opens with the keyboard on the password, and the keyboard takes the room under the sheet.
                assertTrue(where, sheet.password.edit.requestFocus());
                lay(sheet.frame, UPRIGHT_WIDTH, room);
                assertFalse(where + ": two verbs do not fold the sheet", sheet.frame.folded());
                inSightWithField(where + ", on the password", sheet, sheet.password);
                assertTrue(where, sheet.repeat.edit.requestFocus());
                inSightWithField(where + ", on the repeat", sheet, sheet.repeat);
            }
        }
    }

    /** Include files whole with the field; where the two cannot show together, the field whole at the body's top. */
    private static void inSightWithField(final String where, final BackupSheet sheet, final Field field)
    {
        final AirSheet.Frame frame = sheet.frame;
        assertTrue(where + ": the field", whole(frame, field));
        final int span = top(frame, sheet.files) + sheet.files.getHeight() - top(frame, field);
        if (span <= frame.body.getHeight())
        {
            assertTrue(where + ": Include files", whole(frame, sheet.files));
        }
        else
        {
            assertEquals(where + ": the field first", top(frame, frame.body), top(frame, field));
        }
    }

    /**
     * The scroll that keeps Include files in sight comes with the focus of a field only, and never goes up: without a
     * field the body stays at its top as the room shrinks, and once a finger scrolled further, a smaller room takes
     * nothing of it back. The scroll lands at once: an animated one, of the keyboard's resize or of this, would undo
     * the other.
     */
    @Test
    public void the_row_kept_in_sight_moves_nothing_without_a_field_and_never_scrolls_up()
    {
        final BackupSheet sheet = new BackupSheet(context(1f));
        final AirSheet.Frame frame = sheet.frame;
        frame.keepInSight(sheet.files);
        assertFalse(frame.body.isSmoothScrollingEnabled());
        lay(frame, UPRIGHT_WIDTH, UPRIGHT_ROOM);
        lay(frame, UPRIGHT_WIDTH, 400);
        assertEquals("no field, no scroll", 0, frame.body.getScrollY());
        assertFalse("cut at the body's top", whole(frame, sheet.files));
        // A tap on the repeated password, without a resize.
        assertTrue(sheet.repeat.edit.requestFocus());
        assertTrue(whole(frame, sheet.files));
        assertTrue(whole(frame, sheet.repeat));
        toEnd(frame.body);
        final int scrolled = frame.body.getScrollY();
        assertTrue("the field still whole at the end", whole(frame, sheet.repeat));
        lay(frame, UPRIGHT_WIDTH, 380);
        assertTrue("never up: " + frame.body.getScrollY() + " from " + scrolled, frame.body.getScrollY() >= scrolled);
    }

    /** Encrypted backup keeps Include files in sight, right as it adds it, and nothing else there. */
    @Test
    public void the_backup_sheet_keeps_include_files_in_sight()
    {
        final String helper = PowerWiringTest.code("trifa/PasswordBackupHelper.java");
        final String sheet = PowerWiringTest.bare(PowerWiringTest.body(helper, "private static void showBackupSheet("));
        assertTrue(sheet.contains("sheet.add(filesRow,R.dimen.kq_space_16);sheet.keepInSight(filesRow);"));
        assertEquals(1, PowerWiringTest.count(sheet, "keepInSight("));
    }

    // ---- the window and its parts ----

    /** The update window as AirUpdateWindow.show builds it, on a frame as AirSheet's. */
    private static final class UpdateWindow
    {
        final AirSheet.Frame frame;
        final TextView more;
        final TextView update;
        final TextView later;

        UpdateWindow(final Context context)
        {
            frame = frame(context);
            add(frame.top, text(context, "A new update is available", "kq_text_heading"), 0);
            add(frame.top, text(context, "Your version: 0.2.119 (11020)\nNew version: 0.2.120 (11021)",
                                "kq_text_body"), 8);
            add(frame.top, text(context, "What's new", "kq_text_heading"), 16);
            add(frame.top, text(context, NOTES, "kq_text_body"), 8);
            more = add(frame.top, button(context, "More at khandaq.org"), 12);
            update = add(frame.foot, button(context, "Update"), 24);
            later = add(frame.foot, button(context, "Later"), 12);
            // A keyboard stops on them, as on AirScreenKit's buttons with their listeners.
            for (final TextView button : new TextView[]{more, update, later})
            {
                button.setFocusable(true);
            }
        }
    }

    /**
     * The sheet of Encrypted backup as PasswordBackupHelper.showBackupSheet builds it, on a frame as AirSheet's: the
     * title and its warning, the password twice, the rule under them, Include files with its line, and the verb with
     * Cancel.
     */
    private static final class BackupSheet
    {
        final AirSheet.Frame frame;
        final Field password;
        final Field repeat;
        final TextView files;

        BackupSheet(final Context context)
        {
            frame = frame(context);
            add(frame.top, text(context, "Encrypted backup", "kq_text_heading"), 0);
            add(frame.top, text(context, "This password protects the whole profile: messages, media and identity. If "
                                         + "you lose it, the backup cannot be opened; there is no recovery.",
                                "kq_text_body"), 8);
            password = add(frame.top, new Field(context, "Backup password"), 16);
            repeat = add(frame.top, new Field(context, "Repeat password"), 12);
            add(frame.top, text(context, "At least 8 characters, with a letter and a digit.", "kq_text_caption"), 6);
            files = add(frame.top, row(context, "Include files (0 B)"), 16);
            add(frame.top, text(context, "Photos, videos, voice messages and files of every chat that are on this "
                                         + "device.", "kq_text_caption"), 4);
            add(frame.foot, button(context, "Choose where to save"), 24);
            add(frame.foot, button(context, "Cancel"), 12);
        }
    }

    /**
     * A field as AirStepKit.LineField: its frame at least the touch target high, the text field centred in it. The
     * frame is the field as the sheet holds it, and shows whole.
     */
    private static final class Field extends LinearLayout
    {
        final EditText edit;

        Field(final Context context, final String hint)
        {
            super(context);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight(dp("kq_size_target_android"));
            edit = new EditText(context);
            edit.setTextSize(TypedValue.COMPLEX_UNIT_SP, BubbleTokens.dimension("kq_text_body"));
            edit.setHint(hint);
            edit.setBackground(null);
            final int pad = dp("kq_space_12");
            edit.setPaddingRelative(pad, pad, pad, pad);
            edit.setSingleLine(true);
            addView(edit, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
    }

    /** A row as AirSettingRow: its words between the paddings of a row, at least a settings row high. */
    private static TextView row(final Context context, final String words)
    {
        final TextView row = text(context, words, "kq_text_body");
        row.setMinHeight(dp("kq_size_settings_row"));
        row.setPaddingRelative(dp("kq_spacing_row_inline"), dp("kq_spacing_row_block"), dp("kq_spacing_row_inline"),
                               dp("kq_spacing_row_block"));
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private static Context context(final float font)
    {
        return BubbleTokens.context(ApplicationProvider.getApplicationContext(), font);
    }

    /** A frame with the grip and the paddings of AirSheet's. */
    private static AirSheet.Frame frame(final Context context)
    {
        final AirSheet.Frame frame = new AirSheet.Frame(context);
        frame.column.setPaddingRelative(dp("kq_space_16"), dp("kq_space_8"), dp("kq_space_16"), dp("kq_space_24"));
        final LinearLayout.LayoutParams grip = new LinearLayout.LayoutParams(dp("kq_size_grip_width"),
                                                                             dp("kq_size_grip_height"));
        grip.gravity = Gravity.CENTER_HORIZONTAL;
        grip.bottomMargin = dp("kq_space_12");
        frame.column.addView(new View(context), 0, grip);
        return frame;
    }

    private static int dp(final String token)
    {
        return Math.round(BubbleTokens.dimension(token));
    }

    private static <V extends View> V add(final LinearLayout into, final V view, final int topMargin)
    {
        final LinearLayout.LayoutParams params = AirScreenKit.matchWidth();
        params.topMargin = topMargin;
        into.addView(view, params);
        return view;
    }

    private static TextView text(final Context context, final String words, final String size)
    {
        final TextView text = new TextView(context);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, BubbleTokens.dimension(size));
        text.setText(words);
        return text;
    }

    /** The kit's button: one line, at least the touch target high (Widget.KQ.Air.Button). */
    private static TextView button(final Context context, final String label)
    {
        final TextView button = text(context, label, "kq_text_label");
        button.setMinHeight(dp("kq_size_target_android"));
        button.setGravity(Gravity.CENTER);
        button.setMaxLines(1);
        return button;
    }

    /** The frame in the room a sheet has: its width, and its height at most. */
    private static void lay(final AirSheet.Frame frame, final int width, final int room)
    {
        frame.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                      View.MeasureSpec.makeMeasureSpec(room, View.MeasureSpec.AT_MOST));
        frame.layout(0, 0, frame.getMeasuredWidth(), frame.getMeasuredHeight());
    }

    /** A scroll to the end, as a finger takes it: NestedScrollView stops it at its child's end. */
    private static void toEnd(final NestedScrollView scroller)
    {
        scroller.scrollTo(0, scroller.getChildAt(0).getHeight());
    }

    /** The top of {@code view} on the frame's face, the scrolls of the frame and of the body taken off. */
    private static int top(final AirSheet.Frame frame, final View view)
    {
        int y = 0;
        View at = view;
        while (at != frame)
        {
            y += at.getTop();
            final View parent = (View) at.getParent();
            y -= parent.getScrollY();
            at = parent;
        }
        return y;
    }

    /** Whether all of {@code view} shows: on the frame's face and, in the body, in the body's window. */
    private static boolean whole(final AirSheet.Frame frame, final View view)
    {
        final int top = top(frame, view);
        final int bottom = top + view.getHeight();
        if (view.getHeight() == 0 || top < 0 || bottom > frame.getHeight())
        {
            return false;
        }
        for (View at = view; at != frame; at = (View) at.getParent())
        {
            if (at.getParent() == frame.body)
            {
                final int bodyTop = top(frame, frame.body);
                return top >= bodyTop && bottom <= bodyTop + frame.body.getHeight();
            }
        }
        return true;
    }

    /** The scroll BottomSheetBehavior follows: its findScrollingChild over the sheet's content. */
    private static View scrollFollowed(final View view)
    {
        if (view.getVisibility() != View.VISIBLE)
        {
            return null;
        }
        if (view.isNestedScrollingEnabled())
        {
            return view;
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final View found = scrollFollowed(group.getChildAt(i));
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * CoordinatorLayout with BottomSheetBehavior at STATE_EXPANDED as material 1.13.0 has them, for the nested scroll:
     * every vertical one comes to it, and of a drag down it takes what the view it follows (findScrollingChild) cannot
     * scroll back, and moves the sheet by that (onNestedPreScroll); the scroll of any other view it lets by.
     */
    private static final class Sheet extends FrameLayout implements NestedScrollingParent3
    {
        private final NestedScrollingParentHelper helper = new NestedScrollingParentHelper(this);
        /** How far the sheet went down. */
        int down;

        private Sheet(final AirSheet.Frame frame)
        {
            super(frame.getContext());
            addView(frame, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                        ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        /**
         * The frame on a sheet of that room, in a window: a view scrolled with its parent learns how far it went from
         * its place in the window (NestedScrollView's scroll offset), which a view out of a window does not have.
         */
        static Sheet over(final AirSheet.Frame frame, final int width, final int room)
        {
            final Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
            final Sheet sheet = new Sheet(frame);
            final FrameLayout content = new FrameLayout(screen);
            content.addView(sheet, new FrameLayout.LayoutParams(width, room));
            screen.setContentView(content);
            shadowOf(Looper.getMainLooper()).idle();
            assertTrue(sheet.isAttachedToWindow());
            assertEquals(room, sheet.getHeight());
            return sheet;
        }

        @Override
        public boolean onStartNestedScroll(@NonNull final View child, @NonNull final View target, final int axes,
                                           final int type)
        {
            return (axes & ViewCompat.SCROLL_AXIS_VERTICAL) != 0;
        }

        @Override
        public void onNestedScrollAccepted(@NonNull final View child, @NonNull final View target, final int axes,
                                           final int type)
        {
            helper.onNestedScrollAccepted(child, target, axes, type);
        }

        @Override
        public void onStopNestedScroll(@NonNull final View target, final int type)
        {
            helper.onStopNestedScroll(target, type);
        }

        @Override
        public void onNestedPreScroll(@NonNull final View target, final int dx, final int dy,
                                      @NonNull final int[] consumed, final int type)
        {
            if (type == ViewCompat.TYPE_TOUCH && target == scrollFollowed(getChildAt(0)) && dy < 0
                && !target.canScrollVertically(-1))
            {
                consumed[1] = dy;
                down -= dy;
            }
        }

        @Override
        public void onNestedScroll(@NonNull final View target, final int dxConsumed, final int dyConsumed,
                                   final int dxUnconsumed, final int dyUnconsumed, final int type,
                                   @NonNull final int[] consumed)
        {
        }

        @Override
        public void onNestedScroll(@NonNull final View target, final int dxConsumed, final int dyConsumed,
                                   final int dxUnconsumed, final int dyUnconsumed, final int type)
        {
        }

        @Override
        public int getNestedScrollAxes()
        {
            return helper.getNestedScrollAxes();
        }
    }

    /**
     * A finger put down at {@code from} and moved to {@code to} in steps of 10 px, then lifted off by a cancel: a lift
     * would fling, and a fling needs frames.
     */
    private static void drag(final View sheet, final int from, final int to)
    {
        final long down = SystemClock.uptimeMillis();
        sheet.dispatchTouchEvent(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, 40, from, 0));
        final int steps = Math.max(1, Math.abs(to - from) / 10);
        for (int i = 1; i <= steps; i++)
        {
            sheet.dispatchTouchEvent(MotionEvent.obtain(down, down + 16L * i, MotionEvent.ACTION_MOVE, 40,
                                                        from + (to - from) * i / steps, 0));
        }
        sheet.dispatchTouchEvent(MotionEvent.obtain(down, down + 16L * (steps + 1), MotionEvent.ACTION_CANCEL, 40,
                                                    to, 0));
    }

    /** What a drag of {@code length} px scrolls: NestedScrollView takes the touch slop for its start. */
    private static int past(final Context context, final int length)
    {
        return length - ViewConfiguration.get(context).getScaledTouchSlop();
    }

    private static MotionEvent touch(final int action, final int y)
    {
        final long now = SystemClock.uptimeMillis();
        return MotionEvent.obtain(now, now, action, 40, y, 0);
    }
}
