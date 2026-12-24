package com.zoffcc.applications.trifa;

import android.content.Context;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;

import androidx.appcompat.view.ActionMode;
import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static com.zoffcc.applications.trifa.BubbleRows.FILL;
import static com.zoffcc.applications.trifa.BubbleRows.GROUND;
import static com.zoffcc.applications.trifa.BubbleRows.SCRIM;
import static com.zoffcc.applications.trifa.BubbleRows.SELECTED;
import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C03 Select, 20.12.2026): a service line, which nobody wrote (the auto-delete timer's with a
 * person, the app's in a group), takes no part in Select, as its row has no mark: a tap on it, a finger's or
 * TalkBack's, picks nothing, counts nothing and fills no plate; held down with no window for its menu it starts no
 * Select; and its menu has no Select (AirMessageMenu), the rest of the menu as it was. As iOS in a chat with a person
 * (ChatPrivateController canEditRowAt). Until then a tap in Select picked it: the bar counted it, and its plate took
 * the selected fill. A message beside it is picked as before.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class SelectServiceLineTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    /** The message the menu's Select left picked. */
    private static final long PICKED = 51L;
    private static final long LINE = 52L;
    /** A message beside the service line. */
    private static final long NEXT = 53L;
    private static final long FILE = 54L;

    private SelectTakesTheFieldTest.FakeMode mode;

    /** A row and its bubble. */
    private static final class Row
    {
        AirBubbleRow row;
        AirBubbleLayout bubble;
    }

    @Before
    public void setUp()
    {
        clearChoices();
        endSelect();
    }

    @After
    public void tearDown()
    {
        clearChoices();
        endSelect();
    }

    // ---- with a person ----

    @Test
    public void with_a_person_a_tap_in_select_picks_no_service_line_of_the_timer()
    {
        clickInADirectChat(false);
    }

    @Test
    public void with_a_person_talkback_in_select_picks_no_service_line_of_the_timer()
    {
        clickInADirectChat(true);
    }

    private void clickInADirectChat(final boolean talkBack)
    {
        final Context chat = BubbleTokens.context(Robolectric.buildActivity(MessageListActivity.class).get(), 1f);
        final Message line = timerLine();
        final Message next = text(NEXT);
        final Row lineRow = row(chat, AirBubbleRow.Side.CENTER);
        lineRow.row.setOnClickListener(v -> MessageListActivity.onClick_message_helper(v, false, line));
        final Row nextRow = row(chat, AirBubbleRow.Side.START);
        nextRow.row.setOnClickListener(v -> MessageListActivity.onClick_message_helper(v, false, next));

        MainActivity.selected_messages.add(PICKED);
        MainActivity.selected_messages_text_only.add(PICKED);
        mode = selectBar();
        MessageListActivity.amode = mode;
        MessageListActivity.amode_save_menu_item = mode.menu.findItem(R.id.action_save);
        MessageListActivity.amode_info_menu_item = mode.menu.findItem(R.id.action_info);

        click(lineRow, talkBack);
        assertLineNotPicked(MainActivity.selected_messages, MainActivity.selected_messages_text_only, lineRow);
        assertFalse("Select goes on", mode.finished);

        click(nextRow, talkBack);
        assertEquals(Arrays.asList(PICKED, NEXT), new ArrayList<>(MainActivity.selected_messages));
        assertTrue(nextRow.bubble.isChosen());
        assertTrue(nextRow.row.isChecked());
    }

    @Test
    public void with_a_person_the_timers_line_held_down_with_no_window_for_its_menu_starts_no_select()
    {
        final Context chat = BubbleTokens.context(Robolectric.buildActivity(MessageListActivity.class).get(), 1f);
        // A row on no screen: no window for the menu.
        final Row lineRow = row(chat, AirBubbleRow.Side.CENTER);
        final MessageListActivity.long_click_message_return held =
                MessageListActivity.onLongClick_message_helper(chat, lineRow.row, false, timerLine());
        assertTrue(held.ret_value);
        assertFalse("it stays out of the choice", held.is_selected);
        assertTrue("nothing picked: " + MainActivity.selected_messages, MainActivity.selected_messages.isEmpty());
        assertTrue(MainActivity.selected_messages_text_only.isEmpty());
        assertNull("no bar of Select", MessageListActivity.amode);
    }

    // ---- in a group ----

    @Test
    public void in_a_group_a_tap_in_select_picks_no_service_line()
    {
        clickInAGroup(false);
    }

    @Test
    public void in_a_group_talkback_in_select_picks_no_service_line()
    {
        clickInAGroup(true);
    }

    private void clickInAGroup(final boolean talkBack)
    {
        final Context chat = BubbleTokens.context(Robolectric.buildActivity(GroupMessageListActivity.class).get(), 1f);
        final GroupMessage line = groupLine();
        final GroupMessage next = GroupSystemLineTest.systemRow("salam");
        next.id = NEXT;
        next.tox_group_peer_pubkey = "B1B2C3D4B1B2C3D4B1B2C3D4B1B2C3D4B1B2C3D4B1B2C3D4B1B2C3D4B1B2C3D4";
        next.tox_group_peername = "Bilal";
        // A file of a member whose key toxcore could not give has the app's key, and is drawn as a file, with its mark.
        final GroupMessage file = groupLine();
        file.id = FILE;
        file.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        file.text = "photo.jpg";
        final Row lineRow = row(chat, AirBubbleRow.Side.CENTER);
        lineRow.row.setOnClickListener(v -> GroupMessageListActivity.onClick_message_helper(v, false, line));
        final Row nextRow = row(chat, AirBubbleRow.Side.START);
        nextRow.row.setOnClickListener(v -> GroupMessageListActivity.onClick_message_helper(v, false, next));
        final Row fileRow = row(chat, AirBubbleRow.Side.START);
        fileRow.row.setOnClickListener(v -> GroupMessageListActivity.onClick_message_helper(v, false, file));

        MainActivity.selected_group_messages.add(PICKED);
        MainActivity.selected_group_messages_text_only.add(PICKED);
        mode = selectBar();
        GroupMessageListActivity.amode = mode;
        GroupMessageListActivity.amode_save_menu_item = mode.menu.findItem(R.id.action_save);
        GroupMessageListActivity.amode_info_menu_item = mode.menu.findItem(R.id.action_info);

        click(lineRow, talkBack);
        assertLineNotPicked(MainActivity.selected_group_messages, MainActivity.selected_group_messages_text_only,
                            lineRow);
        assertFalse("Select goes on", mode.finished);

        click(nextRow, talkBack);
        click(fileRow, talkBack);
        assertEquals(Arrays.asList(PICKED, NEXT, FILE), new ArrayList<>(MainActivity.selected_group_messages));
        assertTrue(nextRow.bubble.isChosen());
        assertTrue(nextRow.row.isChecked());
        assertTrue(fileRow.row.isChecked());
    }

    @Test
    public void in_a_group_a_service_line_held_down_with_no_window_for_its_menu_starts_no_select()
    {
        final Context chat = BubbleTokens.context(Robolectric.buildActivity(GroupMessageListActivity.class).get(), 1f);
        final Row lineRow = row(chat, AirBubbleRow.Side.CENTER);
        final GroupMessageListActivity.long_click_message_return held =
                GroupMessageListActivity.onLongClick_message_helper(chat, lineRow.row, false, groupLine());
        assertTrue(held.ret_value);
        assertFalse("it stays out of the choice", held.is_selected);
        assertTrue("nothing picked: " + MainActivity.selected_group_messages,
                   MainActivity.selected_group_messages.isEmpty());
        assertTrue(MainActivity.selected_group_messages_text_only.isEmpty());
        assertNull("no bar of Select", GroupMessageListActivity.amode);
    }

    // ---- the menu ----

    @Test
    public void the_menu_tells_its_items_of_a_service_line_in_either_chat()
    {
        final String popup = read(JAVA + "AirMessagePopup.java");
        // With a person: the auto-delete timer's line, as the log draws it (AirTranscript).
        assertInOrder(bare(body(popup, "static boolean openDirect(")), "held.serviceLine=AutoDeleteFriend.isLine(m);",
                      "held.facts=facts(context,");
        // In a group: a text of the app's own key, as before for Copy Link; KHANDAQ (GRP-16, docs/DESIGN-group-topics.md
        // 12.3): an event of a topic too (GroupMessageLayoutHelper.isServiceLine, AirMessageMenuWiringTest).
        assertInOrder(bare(body(popup, "static boolean openGroup(")),
                      "held.serviceLine=GroupMessageLayoutHelper.isServiceLine(m);}",
                      "held.facts=facts(context,");
        // The menu leaves Select out for it, and nothing else (AirMessageMenuTest).
        assertTrue(bare(body(popup, "private static AirMessageMenu.Facts facts(")).contains(
                "facts.serviceLine=held.serviceLine;"));
    }

    // ---- fixtures ----

    /** A finger's tap, which ends in the row's click, or TalkBack's double tap, its action of a click. */
    private static void click(final Row r, final boolean talkBack)
    {
        if (talkBack)
        {
            assertTrue(r.row.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
        }
        else
        {
            assertTrue(r.row.performClick());
        }
    }

    /** The choice holds the message picked alone: the service line is neither counted nor filled. */
    private static void assertLineNotPicked(final List<Long> choice, final List<Long> texts, final Row line)
    {
        assertEquals("the count stays", Collections.singletonList(PICKED), new ArrayList<>(choice));
        assertFalse(texts.contains(LINE));
        assertFalse("no selected fill on its plate", line.bubble.isChosen());
        assertFalse(line.row.isChecked());
    }

    /** The service line of the auto-delete timer in a chat with a person (AutoDeleteFriend.isLine). */
    private static Message timerLine()
    {
        final Message line = text(LINE);
        line.direction = 1;
        line.message_id = -1;
        line.resend_count = AutoDeleteFriend.LINE_RESEND_COUNT;
        line.text = "You set messages to auto-delete after 1 day.";
        assertTrue(AutoDeleteFriend.isLine(line));
        return line;
    }

    private static Message text(final long id)
    {
        final Message m = new Message();
        m.id = id;
        m.tox_friendpubkey = "A1A2A3A4A1A2A3A4A1A2A3A4A1A2A3A4A1A2A3A4A1A2A3A4A1A2A3A4A1A2A3A4";
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = "salam";
        return m;
    }

    /** A service line of a group: a member came in, in the app's words. */
    private static GroupMessage groupLine()
    {
        final GroupMessage line = GroupSystemLineTest.systemRow("Bilal joined the group");
        line.id = LINE;
        return line;
    }

    /** The bar of Select at the top, its menu made from its file; what it does is not asked here. */
    private static SelectTakesTheFieldTest.FakeMode selectBar()
    {
        final SelectTakesTheFieldTest.FakeMode bar = new SelectTakesTheFieldTest.FakeMode(
                ApplicationProvider.getApplicationContext(), new ActionMode.Callback()
        {
            @Override
            public boolean onCreateActionMode(final ActionMode mode, final Menu menu)
            {
                return true;
            }

            @Override
            public boolean onPrepareActionMode(final ActionMode mode, final Menu menu)
            {
                return false;
            }

            @Override
            public boolean onActionItemClicked(final ActionMode mode, final MenuItem item)
            {
                return false;
            }

            @Override
            public void onDestroyActionMode(final ActionMode mode)
            {
            }
        });
        bar.getMenuInflater().inflate(R.menu.toolbar_message_activity, bar.menu);
        return bar;
    }

    /** A row of the log on its side with a bubble in it, as the rows of the chats hold theirs. */
    private static Row row(final Context chat, final AirBubbleRow.Side side)
    {
        final Row r = new Row();
        r.row = new AirBubbleRow(chat);
        final LinearLayout body = new LinearLayout(chat);
        body.setOrientation(LinearLayout.VERTICAL);
        r.row.addView(body, wrap());
        r.bubble = new AirBubbleLayout(chat);
        r.bubble.setLook(side == AirBubbleRow.Side.CENTER ? AirBubbleLayout.Kind.LINE : AirBubbleLayout.Kind.BUBBLE,
                         FILL, SELECTED, GROUND, SCRIM);
        r.bubble.addView(new View(chat), wrap());
        body.addView(r.bubble, wrap());
        r.row.setSide(side);
        return r;
    }

    private static LinearLayout.LayoutParams wrap()
    {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static void clearChoices()
    {
        MainActivity.selected_messages.clear();
        MainActivity.selected_messages_text_only.clear();
        MainActivity.selected_messages_incoming_file.clear();
        MainActivity.selected_group_messages.clear();
        MainActivity.selected_group_messages_text_only.clear();
        MainActivity.selected_group_messages_incoming_file.clear();
    }

    private static void endSelect()
    {
        MessageListActivity.amode = null;
        MessageListActivity.amode_save_menu_item = null;
        MessageListActivity.amode_info_menu_item = null;
        GroupMessageListActivity.amode = null;
        GroupMessageListActivity.amode_save_menu_item = null;
        GroupMessageListActivity.amode_info_menu_item = null;
    }
}
