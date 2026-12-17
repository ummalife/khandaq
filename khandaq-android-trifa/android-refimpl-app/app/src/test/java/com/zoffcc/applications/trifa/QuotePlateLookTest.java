package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.w3c.dom.Element;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C03 reply and edit): the bar over the field as the kit's quote: on the surface, 12 in from its
 * sides; the glyph of what the field does (reply, or the pencil of an edit) in the action colour; a stripe of the action
 * colour as tall as the words; the name in the action colour and the words in the second ink; the X a round 48, 12
 * after the words. What the bar does (the reply kept, the edit and its old text, the search that holds the field, the
 * circle quoted) is unchanged and tested where it was. Read from the layout and the sources, as the other audit tests.
 */
public class QuotePlateLookTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String BAR = "src/main/res/layout/chat_reply_preview_bar.xml";

    @Test
    public void the_bar_is_the_kits_quote_on_the_surface()
    {
        final Element bar = PresenceInTitleTest.xml(BAR).getDocumentElement();
        assertEquals("@+id/chat_reply_preview_bar", bar.getAttribute("android:id"));
        assertEquals("?attr/kqSurface", bar.getAttribute("android:background"));
        assertEquals("@dimen/kq_space_12", bar.getAttribute("android:paddingStart"));
        assertEquals("@dimen/kq_space_12", bar.getAttribute("android:paddingEnd"));
        assertEquals("@dimen/kq_space_8", bar.getAttribute("android:paddingTop"));
        assertEquals("", bar.getAttribute("android:paddingBottom"));

        final Element glyph = PresenceInTitleTest.byId(bar, "chat_reply_glyph");
        assertEquals("@drawable/kq_ic_reply", glyph.getAttribute("android:src"));
        assertEquals("?attr/kqAccent", glyph.getAttribute("app:tint"));
        assertEquals("@dimen/kq_space_12", glyph.getAttribute("android:layout_marginEnd"));
        assertEquals("no", glyph.getAttribute("android:importantForAccessibility"));

        final Element stripe = PresenceInTitleTest.byId(bar, "chat_reply_accent_bar");
        assertEquals("?attr/kqAccent", stripe.getAttribute("android:background"));
        assertEquals("match_parent", stripe.getAttribute("android:layout_height"));
        // The kit's rule of a quote, 3 (stroke-rule).
        assertEquals("@dimen/kq_stroke_rule", stripe.getAttribute("android:layout_width"));
        assertEquals(3f, BubbleTokens.dimension("kq_stroke_rule"), 0f);
        final Element quote = (Element) stripe.getParentNode();
        assertEquals("wrap_content", quote.getAttribute("android:layout_height"));
        assertEquals("@dimen/kq_space_12", quote.getAttribute("android:layout_marginEnd"));
        assertEquals("1", quote.getAttribute("android:layout_weight"));

        final Element name = PresenceInTitleTest.byId(bar, "chat_reply_header");
        assertEquals("?attr/kqAccent", name.getAttribute("android:textColor"));
        assertEquals("@style/TextAppearance.KQ.Quote.Title", name.getAttribute("android:textAppearance"));
        final Element words = PresenceInTitleTest.byId(bar, "chat_reply_preview_text");
        assertEquals("?attr/kqInk2", words.getAttribute("android:textColor"));
        assertEquals("@style/TextAppearance.KQ.Quote.Text", words.getAttribute("android:textAppearance"));
        assertEquals("2", words.getAttribute("android:maxLines"));

        final Element close = PresenceInTitleTest.byId(bar, "chat_reply_cancel");
        assertEquals("@dimen/kq_size_target_android", close.getAttribute("android:layout_width"));
        assertEquals("@dimen/kq_size_target_android", close.getAttribute("android:layout_height"));
        assertEquals("@drawable/air_bg_composer_button", close.getAttribute("android:background"));
        assertEquals("@drawable/kq_ic_x", close.getAttribute("android:src"));
        assertEquals("@string/chat_reply_cancel", close.getAttribute("android:contentDescription"));
        // Its first frame in the second ink; styleReplyBar gives it the pressed ink (air_icon_button_tint).
        assertEquals("?attr/kqInk2", close.getAttribute("app:tint"));
        // The circle quoted stays (CircleQuote).
        assertTrue(PresenceInTitleTest.hasId(bar, "circle_quote_picture"));
    }

    @Test
    public void the_glyph_says_reply_or_edit_and_the_colours_are_the_palettes()
    {
        final String controller = ChatPinsTest.read(JAVA + "ChatReplyPreviewController.java");
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.body(controller, "private static void showEditBar(")),
                                   "applyTheme(context);showGlyph(R.drawable.kq_ic_pencil);",
                                   "headerView.setText(context.getString(R.string.chat_edit_header));");
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.body(controller, "private static void show(")),
                                   "applyTheme(context);showGlyph(R.drawable.kq_ic_reply);",
                                   "headerView.setText(barTitle(context,meta));");
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(controller, "static void bind("))
                               .contains("glyphView=activity.findViewById(R.id.chat_reply_glyph);"));
        // The view goes with the screen, as the bar's others do.
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(controller, "static void unbind("))
                               .contains("previewView=null;glyphView=null;"));

        final String style = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirChatPanel.java"),
                                                                 "static void styleReplyBar("));
        assertTrue(style.contains("finalintaccent=AirUi.color(activity,R.color.kq_accent);"));
        assertTrue(style.contains("stripe.setBackgroundColor(accent);"));
        assertTrue(style.contains("ImageViewCompat.setImageTintList(glyph,ColorStateList.valueOf(accent));"));
        assertTrue(style.contains("header.setTextColor(accent);"));
        assertTrue(style.contains("ImageViewCompat.setImageTintList(close,ContextCompat.getColorStateList(activity,"
                                  + "R.color.air_icon_button_tint));"));
        assertFalse("the stripe is the kit's, not hidden", style.contains("setVisibility(View.GONE)"));
    }
}
