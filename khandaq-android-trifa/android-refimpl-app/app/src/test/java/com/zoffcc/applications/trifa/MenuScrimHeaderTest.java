package com.zoffcc.applications.trifa;

import org.junit.Test;

/**
 * KHANDAQ (redesign v2, W1): the menu of a message dims the screen but the header of the conversation, as the kit's:
 * the scrim starts under the header (R.id.toolbar), on every frame it follows the message; the bubbles the message
 * lights stay out of it as before.
 */
public class MenuScrimHeaderTest
{
    @Test
    public void the_dim_starts_under_the_header()
    {
        final String popup = ChatPinsTest.read("src/main/java/com/zoffcc/applications/trifa/AirMessagePopup.java");
        final String cut = ChatPinsTest.bare(ChatPinsTest.body(popup, "private void cutScrim()"));
        ChatPinsTest.assertInOrder(cut, "scrim.leaveOut(lights);",
                                   "finalViewheader=activity.findViewById(R.id.toolbar);",
                                   "clear=Math.max(0,headerAt[1]+header.getHeight()-rootAt[1]);",
                                   "scrim.clearAbove(clear);");
        final String draw = ChatPinsTest.bare(ChatPinsTest.body(popup, "public void draw(@NonNull final Canvas canvas)"));
        ChatPinsTest.assertInOrder(draw, "finalintwhole=canvas.save();",
                                   "canvas.clipRect(bounds.left,Math.max(bounds.top,clearAbove),bounds.right,"
                                   + "bounds.bottom);",
                                   "super.draw(canvas);", "canvas.restoreToCount(whole);");
    }
}
