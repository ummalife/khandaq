package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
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
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AirGroupCallScreenTest
{
    private static final int GROUND = 0xFF101820;
    private Activity activity;
    private LinearLayout chat;
    private View band;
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
        chat.addView(band);
        chat.addView(field);
        chat.addView(screen);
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
}
