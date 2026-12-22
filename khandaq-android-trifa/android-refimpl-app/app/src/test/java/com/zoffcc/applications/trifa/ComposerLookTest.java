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
 * the paperclip, the write field at radius 20 on field-fill with the emoji button inside at its end, and the
 * microphone or send; no rule over it. Since task 42 (compact composer, 22.12.2026) one line is a bar 48 high, the row
 * itself, 4 in from the sides: the field drawn 36 high (size control) in its 48dp row, the targets right against it,
 * the microphone a bare glyph as the paperclip, and only Send on the round plate of the action colour, 36 across; the
 * hint row 24 when it shows. Before it the bar stood 10 in from the sides and the top and 2 over the hint, the field 48
 * high, the microphone and send on the round 48 plate, 4 apart. What the composer does (the mic and send swap, the
 * circle switch, the five lines, the hold to record) is unchanged and tested where it was. Read from the layouts, the
 * drawables and the sources, as the other audit tests.
 */
public class ComposerLookTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";
    private static final String[] LAYOUTS = {RES + "layout/activity_message_list.xml",
                                             RES + "layout/activity_group_message_list.xml"};

    @Test
    public void one_line_is_a_bar_48_high_the_row_itself_4_in_from_the_sides()
    {
        assertEquals(4f, BubbleTokens.dimension("kq_space_4"), 0f);
        assertEquals(48f, BubbleTokens.dimension("kq_size_target_android"), 0f);
        for (final String layout : LAYOUTS)
        {
            final Element root = PresenceInTitleTest.xml(layout).getDocumentElement();
            final Element bar = PresenceInTitleTest.byId(root, "emoji_bar");
            assertEquals(layout, "@drawable/air_bg_composer", bar.getAttribute("android:background"));
            assertEquals(layout, "@dimen/kq_space_4", bar.getAttribute("android:paddingStart"));
            assertEquals(layout, "@dimen/kq_space_4", bar.getAttribute("android:paddingEnd"));
            // Nothing over or under the row: one line is the 48 of its targets.
            for (final String side : new String[]{"padding", "paddingTop", "paddingBottom", "paddingVertical",
                                                  "minHeight"})
            {
                assertEquals(layout + " " + side, "", bar.getAttribute("android:" + side));
            }

            final Element row = PresenceInTitleTest.byId(bar, "emoji_bar_input");
            assertEquals(layout, "bottom", row.getAttribute("android:gravity"));
            final List<Element> parts = children(row);
            assertEquals(layout, 3, parts.size());
            final Element clip = parts.get(0);
            assertEquals(layout, "@+id/ml_button_01", clip.getAttribute("android:id"));
            assertEquals(layout, "@drawable/kq_ic_paperclip", clip.getAttribute("android:src"));
            assertEquals(layout, "@string/air_compose_attach", clip.getAttribute("android:contentDescription"));

            final Element field = parts.get(1);
            assertEquals(layout, "@+id/air_compose_field", field.getAttribute("android:id"));
            assertEquals(layout, "LinearLayout", field.getTagName());
            assertEquals(layout, "@drawable/air_bg_composer_field", field.getAttribute("android:background"));
            assertEquals(layout, "@dimen/kq_size_target_android", field.getAttribute("android:minHeight"));
            assertEquals(layout, "true", field.getAttribute("android:addStatesFromChildren"));
            assertEquals(layout, "", field.getAttribute("android:layout_marginTop"));
            // The smile keeps to the last line, as the paperclip and the microphone do in the row.
            assertEquals(layout, "bottom", field.getAttribute("android:gravity"));
            // The field draws its own space round the pill (a layer of its background), no padding of its own.
            assertEquals(layout, "", field.getAttribute("android:padding"));
            assertEquals(layout, "", field.getAttribute("android:paddingTop"));
            assertEquals(layout, "", field.getAttribute("android:paddingBottom"));
            final List<Element> inField = children(field);
            assertEquals(layout, 2, inField.size());
            final Element text = inField.get(0);
            assertEquals(layout, "@+id/ml_new_message", text.getAttribute("android:id"));
            assertEquals(layout, "1", text.getAttribute("android:layout_weight"));
            assertEquals(layout, "@dimen/kq_space_12", text.getAttribute("android:paddingStart"));
            // 12 over and under the words: one line stands in the middle of the 36 of the pill, and more lines keep 6
            // of the pill over and under them (12 less the 6 of the field's layer).
            assertEquals(layout, "@dimen/kq_space_12", text.getAttribute("android:paddingTop"));
            assertEquals(layout, "@dimen/kq_space_12", text.getAttribute("android:paddingBottom"));
            assertEquals(layout, "@dimen/kq_size_target_android", text.getAttribute("android:minHeight"));
            assertEquals(layout, "wrap_content", text.getAttribute("android:layout_height"));
            assertEquals(layout, "5", text.getAttribute("android:maxLines"));
            final Element emoji = inField.get(1);
            assertEquals(layout, "@+id/insert_emoji", emoji.getAttribute("android:id"));
            assertEquals(layout, "@drawable/kq_ic_smile", emoji.getAttribute("app:srcCompat"));

            final Element action = parts.get(2);
            assertEquals(layout, "@+id/ml_button_recaudio", action.getAttribute("android:id"));

            for (final Element button : new Element[]{clip, emoji, action})
            {
                assertEquals(layout, "@dimen/kq_size_target_android", button.getAttribute("android:layout_width"));
                assertEquals(layout, "@dimen/kq_size_target_android", button.getAttribute("android:layout_height"));
                // Bare glyphs in their targets, right against the field (task 42): the microphone as the paperclip,
                // in the paperclip's tint from the code (AirChatPanel.bareTint), in ink-2 until then.
                assertEquals(layout, "@drawable/air_bg_composer_button", button.getAttribute("android:background"));
                assertEquals(layout, button == action ? "?attr/kqInk2" : "@color/air_icon_button_tint",
                             button.getAttribute("app:tint"));
                assertEquals(layout, "", button.getAttribute("android:layout_marginStart"));
                assertEquals(layout, "", button.getAttribute("android:layout_marginEnd"));
            }

            // The hint row is there only while it says something (AirChatPanel, AirGroupPanel), 24 high with 4 under
            // its words.
            final Element hintRow = PresenceInTitleTest.byId(root, "air_compose_hint_row");
            assertEquals(layout, "@dimen/kq_space_24", hintRow.getAttribute("android:minHeight"));
            assertEquals(layout, "@dimen/kq_space_4", hintRow.getAttribute("android:paddingBottom"));
            assertEquals(layout, "", hintRow.getAttribute("android:paddingTop"));
        }
        assertEquals(24f, BubbleTokens.dimension("kq_space_24"), 0f);
    }

    @Test
    public void the_field_is_field_fill_at_radius_20_drawn_36_high_in_its_48_row_with_no_ring()
    {
        assertEquals(20f, BubbleTokens.dimension("kq_radius_composer"), 0f);
        assertEquals(36f, BubbleTokens.dimension("kq_size_control"), 0f);
        assertEquals(6f, BubbleTokens.dimension("kq_space_6"), 0f);
        // One line: the 48 of the row less 6 over and 6 under it is the 36 of a control; the radius of 20 stops at half
        // of that (GradientDrawable), so one line is round at its ends.
        assertEquals(BubbleTokens.dimension("kq_size_control"),
                     BubbleTokens.dimension("kq_size_target_android") - 2 * BubbleTokens.dimension("kq_space_6"), 0f);
        final String field = PresenceInTitleTest.read(RES + "drawable/air_bg_composer_field.xml");
        final Element layers = PresenceInTitleTest.xml(RES + "drawable/air_bg_composer_field.xml").getDocumentElement();
        assertEquals("layer-list", layers.getTagName());
        final List<Element> items = children(layers);
        assertEquals(1, items.size());
        assertEquals("@dimen/kq_space_6", items.get(0).getAttribute("android:top"));
        assertEquals("@dimen/kq_space_6", items.get(0).getAttribute("android:bottom"));
        assertEquals("", items.get(0).getAttribute("android:left"));
        assertEquals("", items.get(0).getAttribute("android:start"));
        // An InsetDrawable would hand its insets to the field as padding, and the field would grow by them.
        assertFalse(field.contains("<inset"));
        assertFalse(field.contains("<padding"));
        assertEquals(1, count(field, "<solid android:color=\"?attr/kqFieldFill\" />"));
        assertEquals(1, count(field, "<corners android:radius=\"@dimen/kq_radius_composer\" />"));
        // KHANDAQ (redesign v2, W1): no ring of the action colour while focused, as the kit's field.
        assertEquals(0, count(field, "<stroke"));
        assertFalse(field.contains("state_focused"));

        // Send: the round plate of the action colour, 6 in from each side of its 48 target, so 36 across.
        final String send = PresenceInTitleTest.read(RES + "drawable/air_bg_composer_send.xml");
        final Element plate = PresenceInTitleTest.xml(RES + "drawable/air_bg_composer_send.xml").getDocumentElement();
        assertEquals("layer-list", plate.getTagName());
        final List<Element> plateItems = children(plate);
        assertEquals(1, plateItems.size());
        assertEquals("@drawable/air_bg_accent_round", plateItems.get(0).getAttribute("android:drawable"));
        for (final String side : new String[]{"top", "bottom", "left", "right"})
        {
            assertEquals(side, "@dimen/kq_space_6", plateItems.get(0).getAttribute("android:" + side));
        }
        assertFalse(send.contains("<inset"));

        final String button = PresenceInTitleTest.read(RES + "drawable/air_bg_composer_button.xml");
        assertFalse(button.contains("<inset"));
        assertFalse(button.contains("rectangle"));
        assertEquals(2, count(button, "android:shape=\"oval\""));

        final String ground = PresenceInTitleTest.read(RES + "drawable/air_bg_composer.xml");
        assertTrue(ground.contains("<solid android:color=\"?attr/kqSurface\" />"));
        assertFalse("no rule over the composer", ground.contains("kqLine"));
    }

    @Test
    public void the_microphone_is_bare_send_stands_on_the_action_plate_and_the_emoji_glyph_is_the_kits()
    {
        final String panel = ChatPinsTest.read(JAVA + "AirChatPanel.java");
        assertTrue(ChatPinsTest.bare(panel).contains("staticfinalintMIC_PLATE=R.drawable.air_bg_composer_button;"));
        assertTrue(ChatPinsTest.bare(panel).contains("staticfinalintSEND_PLATE=R.drawable.air_bg_composer_send;"));
        assertFalse(panel.contains("MIC_SEND_PLATE"));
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
        // The tint and the plate as the button stands when the panel styles it, a draft's Send too; they turn with the
        // glyph later.
        assertTrue(style.contains("if(micSendinstanceofImageButton){"
                                  + "ChatInputBarHelper.applyLook((ImageButton)micSend);}"));
        assertFalse(style.contains("micSend.setBackgroundResource("));
        // The glyphs are the kit's 22 (icon-composer), centred in their 48.
        assertEquals(22f, BubbleTokens.dimension("kq_size_icon_composer"), 0f);
        assertTrue(style.contains("finalintinset=(res.getDimensionPixelSize(R.dimen.kq_size_target_android)"
                                  + "-res.getDimensionPixelSize(R.dimen.kq_size_icon_composer))/2;"));
        assertTrue(style.contains("for(finalViewbutton:newView[]{activity.findViewById(R.id.ml_button_01),emoji,"
                                  + "micSend}){if(buttoninstanceofImageView){((ImageView)button).setScaleType("
                                  + "ImageView.ScaleType.FIT_CENTER);button.setPaddingRelative(inset,inset,inset,"
                                  + "inset);}}"));
        // The microphone of the recording bar stands on Send's plate.
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(panel, "static void styleVoiceBar("))
                               .contains("send.setBackgroundResource(SEND_PLATE);"));

        // Both conversations ask for the bare microphone in the paperclip's tint (as its layout gives it: no colour
        // resource of its own) and for the plate that turns with the glyph.
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(panel, "static ColorStateList bareTint("))
                               .contains("finalViewclip=activity.findViewById(R.id.ml_button_01);returnclipinstanceof"
                                         + "ImageView?ImageViewCompat.getImageTintList((ImageView)clip):null;"));
        final String micPlate = "micSend.setTag(R.id.air_mic_plate,Boolean.TRUE);";
        final String group = ChatPinsTest.read(JAVA + "AirGroupPanel.java");
        assertEquals(1, count(ChatPinsTest.bare(panel), "micSend.setTag(R.id.air_mic_tint,bareTint(activity));"));
        assertEquals(1, count(ChatPinsTest.bare(group),
                              "micSend.setTag(R.id.air_mic_tint,AirChatPanel.bareTint(activity));"));
        for (final String source : new String[]{panel, group})
        {
            assertEquals(1, count(ChatPinsTest.bare(source), "R.id.air_mic_tint,"));
            assertEquals(1, count(ChatPinsTest.bare(source), micPlate));
        }

        // The plate turns where the glyph does: at a reset to the microphone, at once with animations off, and at the
        // middle of the turn otherwise; only in the design's composer.
        final String helper = ChatPinsTest.read(JAVA + "ChatInputBarHelper.java");
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(helper, "static void applyLook("))
                               .contains("finalbooleansendMode=isSendMode(button);applyIconTint(button,sendMode);"
                                         + "applyPlate(button,sendMode);"));
        final String plate = ChatPinsTest.bare(ChatPinsTest.body(helper, "private static void applyPlate("));
        assertTrue(plate.contains("if(Boolean.TRUE.equals(button.getTag(R.id.air_mic_plate))){"
                                  + "button.setBackgroundResource("
                                  + "sendMode?AirChatPanel.SEND_PLATE:AirChatPanel.MIC_PLATE);}"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(helper, "static void resetMicSendIcon("))
                               .contains("applyIconTint(micSendButton,false);applyPlate(micSendButton,false);"));
        final String update = ChatPinsTest.bare(ChatPinsTest.body(helper, "static void updateMicSendIcon("));
        assertEquals(2, count(update, "applyIconTint(button,showSend);applyPlate(button,showSend);"));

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
                              "ml_button_recaudio.setBackgroundResource(AirChatPanel.MIC_PLATE);"));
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
