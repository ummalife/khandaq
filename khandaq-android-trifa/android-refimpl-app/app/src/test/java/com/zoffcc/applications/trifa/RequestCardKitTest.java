package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C02/C08): a request in the list is the kit's request card: the glyph of a person (of a group for
 * an invitation) in the action colour before the title, the key or where it comes from under the title, what they
 * wrote, then Decline and Accept side by side and as wide, Decline the card's soft button and Accept the action's fill.
 */
public class RequestCardKitTest
{
    @Test
    public void the_card_is_the_kits()
    {
        final String card = ChatPinsTest.read("src/main/res/layout/air_request_card.xml");
        final int glyph = card.indexOf("android:id=\"@+id/air_request_glyph\"");
        final int tag = card.indexOf("android:id=\"@+id/air_request_tag\"");
        final int key = card.indexOf("android:id=\"@+id/air_request_key\"");
        final int message = card.indexOf("android:id=\"@+id/air_request_message\"");
        final int decline = card.indexOf("android:id=\"@+id/air_request_decline\"");
        final int accept = card.indexOf("android:id=\"@+id/air_request_accept\"");
        assertTrue(glyph > 0 && glyph < tag && tag < key && key < message && message < decline && decline < accept);
        assertTrue(card.substring(glyph, card.indexOf("/>", glyph)).contains("android:tint=\"?attr/kqAccent\""));
        final String no = card.substring(decline, card.indexOf("/>", decline));
        assertTrue(no.contains("android:background=\"@drawable/air_bg_button_soft_on_card\""));
        assertTrue(no.contains("android:layout_weight=\"1\""));
        final String yes = card.substring(accept, card.indexOf("/>", accept));
        assertTrue(yes.contains("style=\"@style/Widget.KQ.Air.Button.Accent\""));
        assertTrue(yes.contains("android:textColor=\"?attr/kqOnAccent\""));
        assertTrue(yes.contains("android:layout_weight=\"1\""));
        final String adapter = ChatPinsTest.bare(ChatPinsTest.read("src/main/java/com/zoffcc/applications/trifa/AirAdapter.java"));
        assertTrue(adapter.contains("glyph.setImageResource(next.kind==AirModel.Request.Kind.GROUP_INVITE?R.drawable.kq_ic_users"
                                    + ":R.drawable.kq_ic_user);"));
    }
}
