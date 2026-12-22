package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C07; W6, main 17.12.2026): the group call is a layer over the whole chat. Nothing of the chat
 * is hidden and put back from what it was: what changes under the call while it shows (the band of a lost network
 * coming or going) is as its owner left it when the call goes. While the call shows, no touch, no TalkBack and no
 * focus reach the chat; after, the chat has them again and styles its bars its own way.
 * <p>
 * W7: while the video goes on behind the chat, the chat's strip shows (the kit's `minimized`); after your End the
 * layer shows the call's end in place of the call (the kit's `ended`) until Back to chat.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AirGroupCallScreenTest
{
    private static final int GROUND = 0xFF101820;
    private Activity activity;
    private LinearLayout chat;
    private View band;
    private View strip;
    private LinearLayout ended;
    private EditText field;
    private LinearLayout screen;
    private AirGroupCallScreen call;
    private int chatStyled;

    @Before
    public void setUp()
    {
        activity = Robolectric.buildActivity(Activity.class).setup().get();
        chat = new LinearLayout(activity);
        chat.setOrientation(LinearLayout.VERTICAL);
        chat.setPadding(0, 63, 0, 42);
        band = new View(activity);
        band.setVisibility(View.GONE);
        field = new EditText(activity);
        screen = new LinearLayout(activity);
        screen.setVisibility(View.GONE);
        screen.setBackgroundColor(GROUND);
        strip = new LinearLayout(activity);
        strip.setId(R.id.ngc_call_strip);
        strip.setVisibility(View.GONE);
        ended = new LinearLayout(activity);
        ended.setId(R.id.ngc_call_ended);
        ended.setVisibility(View.GONE);
        ended.setPadding(20, 0, 20, 0);
        chat.addView(strip);
        chat.addView(band);
        chat.addView(field);
        chat.addView(screen);
        chat.addView(ended);
        activity.setContentView(chat);
        chatStyled = 0;
        call = new AirGroupCallScreen(activity, screen, root -> {
            assertSame(chat, root);
            chatStyled++;
        });
    }

    @Test
    public void the_call_lies_over_the_chat_and_hides_nothing_of_it()
    {
        final ViewGroup content = activity.findViewById(android.R.id.content);
        assertSame(content, screen.getParent());
        assertEquals(-1, chat.indexOfChild(screen));
        assertTrue(screen.isClickable());

        field.requestFocus();
        call.show("Trip to Elbrus");
        assertTrue(call.isShown());
        assertEquals(View.VISIBLE, screen.getVisibility());
        assertSame("the call above the chat", screen, content.getChildAt(content.getChildCount() - 1));
        assertEquals(View.VISIBLE, chat.getVisibility());
        assertEquals(View.VISIBLE, field.getVisibility());
        assertEquals(View.GONE, band.getVisibility());
        // No TalkBack, no focus for the chat under it; the call keeps out of the bars as the chat does.
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, chat.getImportantForAccessibility());
        assertEquals(ViewGroup.FOCUS_BLOCK_DESCENDANTS, chat.getDescendantFocusability());
        assertFalse(field.hasFocus());
        assertEquals("the bars on the call's ground", GROUND, activity.getWindow().getStatusBarColor());
        assertEquals(63, screen.getPaddingTop());
        assertEquals(42, screen.getPaddingBottom());
        assertEquals(0, chatStyled);
    }

    @Test
    public void what_changes_under_the_call_is_right_when_it_goes()
    {
        call.show("Trip to Elbrus");
        // The network goes while the call shows: the band comes under it.
        band.setVisibility(View.VISIBLE);
        call.hide();
        assertEquals("the band its owner showed stays", View.VISIBLE, band.getVisibility());

        call.show("Trip to Elbrus");
        // The network comes back while the call shows: the band goes under it.
        band.setVisibility(View.GONE);
        call.hide();
        assertEquals("the band its owner took away stays away", View.GONE, band.getVisibility());
    }

    @Test
    public void the_chat_has_its_touch_talkback_focus_and_bars_again_when_the_call_goes()
    {
        call.show("Trip to Elbrus");
        call.hide();
        assertFalse(call.isShown());
        assertEquals(View.GONE, screen.getVisibility());
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO, chat.getImportantForAccessibility());
        assertEquals(ViewGroup.FOCUS_AFTER_DESCENDANTS, chat.getDescendantFocusability());
        assertEquals("the chat styles its bars its own way", 1, chatStyled);
        // A second hide changes nothing.
        call.hide();
        assertEquals(1, chatStyled);
    }

    @Test
    public void the_strip_shows_while_the_video_goes_on_behind_the_chat()
    {
        assertEquals(0L, call.seconds());
        call.started();
        call.show("Trip to Elbrus");
        assertEquals("not under the call", View.GONE, strip.getVisibility());
        call.hide();
        assertEquals("Minimise or Back: the strip under the header", View.VISIBLE, strip.getVisibility());
        call.show("Trip to Elbrus");
        assertEquals("its tap brings the call back, and it goes", View.GONE, strip.getVisibility());
        call.hide();
        assertEquals(View.VISIBLE, strip.getVisibility());
        call.stopped();
        assertEquals("the video stopped: no strip", View.GONE, strip.getVisibility());
        call.hide();
        assertEquals(View.GONE, strip.getVisibility());
    }

    @Test
    public void the_strip_says_in_call_and_the_time_with_the_app_s_separator()
    {
        assertEquals("In call" + AirForward.DOT + "4:12", AirGroupCallScreen.stripWords("In call", "4:12"));
        assertEquals("In call, 4:12", AirGroupCallScreen.stripSpoken("In call", "4:12", SpokenJoin.ENGLISH));
        assertEquals("In call", AirGroupCallScreen.stripWords("In call", ""));
        assertEquals("In call", AirGroupCallScreen.stripSpoken("In call", "", SpokenJoin.ENGLISH));
    }

    @Test
    public void the_call_s_end_lies_over_the_chat_in_place_of_the_call_until_back_to_chat()
    {
        final ViewGroup content = activity.findViewById(android.R.id.content);
        assertSame("a layer as the call is", content, ended.getParent());
        assertTrue(ended.isClickable());
        call.started();
        call.show("Trip to Elbrus");
        call.stopped();
        call.showEnded("Trip to Elbrus", 252L);
        assertTrue(call.isShown());
        assertTrue(call.isShowingEnd());
        assertEquals(View.GONE, screen.getVisibility());
        assertEquals(View.VISIBLE, ended.getVisibility());
        assertSame("the end above the chat", ended, content.getChildAt(content.getChildCount() - 1));
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, chat.getImportantForAccessibility());
        assertEquals(View.GONE, strip.getVisibility());
        assertEquals("its own sides inside the bars' insets", 20, ended.getPaddingLeft());
        assertEquals(63, ended.getPaddingTop());
        assertEquals(0, chatStyled);

        // Back to chat (or Back).
        call.hide();
        assertFalse(call.isShown());
        assertFalse(call.isShowingEnd());
        assertEquals(View.GONE, ended.getVisibility());
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO, chat.getImportantForAccessibility());
        assertEquals(1, chatStyled);
        assertEquals("no strip after the end", View.GONE, strip.getVisibility());

        // The next call shows the call again, not its end.
        call.started();
        call.show("Trip to Elbrus");
        assertFalse(call.isShowingEnd());
        assertEquals(View.VISIBLE, screen.getVisibility());
        assertEquals(View.GONE, ended.getVisibility());
    }
}
