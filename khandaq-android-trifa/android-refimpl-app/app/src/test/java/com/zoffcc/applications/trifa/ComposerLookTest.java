package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C04 chat): the composer as the kit draws it, in a conversation with one person and in a group:
 * 10 in from the sides and the top, 2 over the hint; the paperclip, the write field 48 high at radius 20 on field-fill
 * with the emoji button inside at its end and the action colour round it while it has the focus, and the microphone
 * or send on the round 48 plate of the action colour, 4 apart; no rule over it. What the composer does (the mic and
 * send swap, the circle switch, the five lines, the hold to record) is unchanged and tested where it was. Read from
 * the layouts, the drawables and the sources, as the other audit tests.
 */
public class ComposerLookTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";
    private static final String[] LAYOUTS = {RES + "layout/activity_message_list.xml",
                                             RES + "layout/activity_group_message_list.xml"};

    @Test
    public void the_row_is_the_paperclip_the_field_with_the_emoji_inside_and_the_action_plate()
    {
        assertEquals(10f, BubbleTokens.dimension("kq_space_10"), 0f);
        assertEquals(48f, BubbleTokens.dimension("kq_size_target_android"), 0f);
        for (final String layout : LAYOUTS)
        {
            final Element root = PresenceInTitleTest.xml(layout).getDocumentElement();
            final Element bar = PresenceInTitleTest.byId(root, "emoji_bar");
            assertEquals(layout, "@drawable/air_bg_composer", bar.getAttribute("android:background"));
            assertEquals(layout, "@dimen/kq_space_10", bar.getAttribute("android:paddingStart"));
            assertEquals(layout, "@dimen/kq_space_10", bar.getAttribute("android:paddingEnd"));
            assertEquals(layout, "@dimen/kq_space_10", bar.getAttribute("android:paddingTop"));
            assertEquals(layout, "@dimen/kq_space_2", bar.getAttribute("android:paddingBottom"));

            final Element row = PresenceInTitleTest.byId(bar, "emoji_bar_input");
            assertEquals(layout, "bottom", row.getAttribute("android:gravity"));
            final List<Element> parts = children(row);
            assertEquals(layout, 3, parts.size());
            final Element clip = parts.get(0);
            assertEquals(layout, "@+id/ml_button_01", clip.getAttribute("android:id"));
            assertEquals(layout, "@drawable/kq_ic_paperclip", clip.getAttribute("android:src"));
            assertEquals(layout, "@dimen/kq_space_4", clip.getAttribute("android:layout_marginEnd"));
            assertEquals(layout, "@string/air_compose_attach", clip.getAttribute("android:contentDescription"));

            final Element field = parts.get(1);
            assertEquals(layout, "@+id/air_compose_field", field.getAttribute("android:id"));
            assertEquals(layout, "LinearLayout", field.getTagName());
            assertEquals(layout, "@drawable/air_bg_composer_field", field.getAttribute("android:background"));
            assertEquals(layout, "@dimen/kq_size_target_android", field.getAttribute("android:minHeight"));
            assertEquals(layout, "true", field.getAttribute("android:addStatesFromChildren"));
            assertEquals(layout, "", field.getAttribute("android:layout_marginTop"));
            final List<Element> inField = children(field);
            assertEquals(layout, 2, inField.size());
            final Element text = inField.get(0);
            assertEquals(layout, "@+id/ml_new_message", text.getAttribute("android:id"));
            assertEquals(layout, "1", text.getAttribute("android:layout_weight"));
            assertEquals(layout, "@dimen/kq_space_12", text.getAttribute("android:paddingStart"));
            assertEquals(layout, "@dimen/kq_size_target_android", text.getAttribute("android:minHeight"));
            assertEquals(layout, "5", text.getAttribute("android:maxLines"));
            final Element emoji = inField.get(1);
            assertEquals(layout, "@+id/insert_emoji", emoji.getAttribute("android:id"));
            assertEquals(layout, "@drawable/kq_ic_smile", emoji.getAttribute("app:srcCompat"));

            final Element action = parts.get(2);
            assertEquals(layout, "@+id/ml_button_recaudio", action.getAttribute("android:id"));
            assertEquals(layout, "@drawable/air_bg_accent_round", action.getAttribute("android:background"));
            assertEquals(layout, "?attr/kqOnAccent", action.getAttribute("app:tint"));
            assertEquals(layout, "@dimen/kq_space_4", action.getAttribute("android:layout_marginStart"));

            for (final Element button : new Element[]{clip, emoji, action})
            {
                assertEquals(layout, "@dimen/kq_size_target_android", button.getAttribute("android:layout_width"));
                assertEquals(layout, "@dimen/kq_size_target_android", button.getAttribute("android:layout_height"));
            }
            for (final Element round : new Element[]{clip, emoji})
            {
                assertEquals(layout, "@drawable/air_bg_composer_button", round.getAttribute("android:background"));
                assertEquals(layout, "@color/air_icon_button_tint", round.getAttribute("app:tint"));
            }
        }
    }

    @Test
    public void the_field_is_field_fill_at_radius_20_ringed_in_the_action_colour_while_focused_and_buttons_are_round()
    {
        assertEquals(20f, BubbleTokens.dimension("kq_radius_composer"), 0f);
        final String field = PresenceInTitleTest.read(RES + "drawable/air_bg_composer_field.xml");
        assertEquals(2, count(field, "<solid android:color=\"?attr/kqFieldFill\" />"));
        assertEquals(2, count(field, "<corners android:radius=\"@dimen/kq_radius_composer\" />"));
        final String focused = PresenceInTitleTest.between(field, "android:state_focused=\"true\"", "</item>");
        assertTrue(focused.contains(
                "<stroke android:width=\"@dimen/kq_stroke_focus\" android:color=\"?attr/kqAccent\" />"));
        assertEquals(1, count(field, "<stroke"));
        assertEquals(2f, BubbleTokens.dimension("kq_stroke_focus"), 0f);

        final String button = PresenceInTitleTest.read(RES + "drawable/air_bg_composer_button.xml");
        assertFalse(button.contains("<inset"));
        assertFalse(button.contains("rectangle"));
        assertEquals(2, count(button, "android:shape=\"oval\""));

        final String ground = PresenceInTitleTest.read(RES + "drawable/air_bg_composer.xml");
        assertTrue(ground.contains("<solid android:color=\"?attr/kqSurface\" />"));
        assertFalse("no rule over the composer", ground.contains("kqLine"));
    }

    @Test
    public void the_microphone_and_send_stand_on_the_action_plate_and_the_emoji_glyph_is_the_kits()
    {
        final String panel = ChatPinsTest.read(JAVA + "AirChatPanel.java");
        assertTrue(ChatPinsTest.bare(panel).contains("staticfinalintMIC_SEND_PLATE=R.drawable.air_bg_accent_round;"));
        final String send = ChatPinsTest.bare(ChatPinsTest.body(panel, "static Drawable sendIcon(final Context context)"));
        assertTrue(send.contains("newLayerDrawable(newDrawable[]{arrow});"));
        // KHANDAQ (redesign v2, C04): the kit's paper plane of Android, mirrored right to left; the locked recording's
        // Send is the same glyph.
        assertTrue(send.contains("R.drawable.kq_ic_send_horizontal"));
        assertTrue(send.contains("layers.setAutoMirrored(true);"));
        assertFalse(send.contains("kq_ic_arrow_up"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.read(JAVA + "ChatVoiceRecordingUiHelper.java"))
                               .contains("sendButton.setImageDrawable(AirChatPanel.sendIcon(sendButton.getContext()));"));
        assertTrue(send.contains("AirUi.color(context,R.color.kq_on_accent)"));
        assertFalse(send.contains("kq_on_ink"));
        assertFalse(panel.contains("inkPlate("));
        final String glyph = ChatPinsTest.bare(ChatPinsTest.body(panel, "static Drawable emojiGlyph("));
        assertTrue(glyph.contains("panelOpen?R.drawable.kq_ic_keyboard:R.drawable.kq_ic_smile"));
        final String style = ChatPinsTest.bare(ChatPinsTest.body(panel, "static void styleComposer("));
        assertTrue(style.contains("micSend.setBackgroundResource(MIC_SEND_PLATE);"));
        // The glyphs are the kit's 22 (icon-composer), centred in their 48.
        assertEquals(22f, BubbleTokens.dimension("kq_size_icon_composer"), 0f);
        assertTrue(style.contains("finalintinset=(res.getDimensionPixelSize(R.dimen.kq_size_target_android)"
                                  + "-res.getDimensionPixelSize(R.dimen.kq_size_icon_composer))/2;"));
        assertTrue(style.contains("for(finalViewbutton:newView[]{activity.findViewById(R.id.ml_button_01),emoji,"
                                  + "micSend}){if(buttoninstanceofImageView){((ImageView)button).setScaleType("
                                  + "ImageView.ScaleType.FIT_CENTER);button.setPaddingRelative(inset,inset,inset,"
                                  + "inset);}}"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(panel, "static void styleVoiceBar("))
                               .contains("send.setBackgroundResource(MIC_SEND_PLATE);"));

        final String micTint = "micSend.setTag(R.id.air_mic_tint,AirGlyphButton.words(activity,R.color.kq_on_accent));";
        assertTrue(ChatPinsTest.bare(panel).contains(micTint));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirGroupPanel.java")).contains(micTint));

        for (final String name : new String[]{"MessageListActivity.java", "GroupMessageListActivity.java"})
        {
            final String activity = ChatPinsTest.bare(ChatPinsTest.read(JAVA + name));
            assertTrue(name, activity.contains("ContextCompat.getDrawable(this,R.drawable.kq_ic_paperclip);"));
            assertFalse(name, activity.contains("R.drawable.kq_ic_plus"));
            assertTrue(name, activity.contains("AirChatPanel.emojiGlyph(this,false);"));
            assertEquals(name, 1, count(activity, ".this,true);insert_emoji.setImageDrawable(d1);"));
            assertEquals(name, 1, count(activity, ".this,false);insert_emoji.setImageDrawable(d1);"));
            assertFalse(name, activity.contains("gmd_sentiment_satisfied"));
            assertFalse(name, activity.contains("faw_keyboard"));
            assertFalse(name, activity.contains("air_bg_composer_button"));
        }
        assertEquals(3, count(ChatPinsTest.bare(ChatPinsTest.read(JAVA + "MessageListActivity.java")),
                              "ml_button_recaudio.setBackgroundResource(AirChatPanel.MIC_SEND_PLATE);"));
    }

    private static List<Element> children(final Element parent)
    {
        final List<Element> out = new ArrayList<>();
        final NodeList nodes = parent.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++)
        {
            if (nodes.item(i).getNodeType() == Node.ELEMENT_NODE)
            {
                out.add((Element) nodes.item(i));
            }
        }
        return out;
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length()))
        {
            n++;
        }
        return n;
    }
}
