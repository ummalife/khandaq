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

    /**
     * KHANDAQ (redesign v2, C08, the kit's .id-act): the answers carry the kit's glyphs before their words, the cross
     * before Decline in the action colour on the soft button, the check before Accept (Join for an invitation, the same
     * button) in the fill's words colour; the glyph button comes from the layout, so it keeps a layout's constructor.
     */
    @Test
    public void the_answers_carry_the_kits_glyphs()
    {
        final String card = ChatPinsTest.read("src/main/res/layout/air_request_card.xml");
        for (final String id : new String[]{"air_request_decline", "air_request_accept"})
        {
            final int at = card.indexOf("android:id=\"@+id/" + id + "\"");
            assertTrue(id, at > 0);
            assertTrue(id + " is not the glyph button",
                       card.lastIndexOf("<com.zoffcc.applications.trifa.AirGlyphButton", at) > card.lastIndexOf("/>", at));
        }
        final String adapter = ChatPinsTest.bare(ChatPinsTest.read("src/main/java/com/zoffcc/applications/trifa/AirAdapter.java"));
        assertTrue(adapter.contains("finalAirGlyphButtonaccept;finalAirGlyphButtondecline;"));
        assertTrue(adapter.contains("accept.setGlyph(R.drawable.kq_ic_check).yieldGlyphToWords();"
                                    + "decline.setGlyph(R.drawable.kq_ic_x,R.color.kq_accent).yieldGlyphToWords();"));
        final String button = ChatPinsTest.bare(ChatPinsTest.read("src/main/java/com/zoffcc/applications/trifa/AirGlyphButton.java"));
        assertTrue(button.contains("publicAirGlyphButton(finalContextcontext,finalAttributeSetattrs){super(context,attrs);"));
        assertTrue(button.contains("DrawableCompat.setTintList(glyph,words(getContext(),role));"));
    }
}
