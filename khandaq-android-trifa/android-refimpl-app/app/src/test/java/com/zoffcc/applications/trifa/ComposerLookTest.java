package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.ApplicationInfo;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.widget.ImageViewCompat;
import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
 * drawables and the sources, as the other audit tests; and Send's glyph on its plate, the microphone and the paperclip
 * on the ground, drawn in pixels.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ComposerLookTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";
    private static final String[] LAYOUTS = {RES + "layout/activity_message_list.xml",
                                             RES + "layout/activity_group_message_list.xml"};
    /** The buttons drawn 4 times over (the stand-ins' context is at 1dp to 1px): a glyph's stroke in whole pixels. */
    private static final int SCALE = 4;
    /** The least contrast of a glyph against what it stands on (WCAG 2.1, 1.4.11, non-text). */
    private static final double GLYPH_CONTRAST = 3.0;
    /** The least share of the glyph's 22 its strokes cover at that contrast: the kit's glyphs cover about a fifth. */
    private static final double GLYPH_SHARE = 0.05;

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
        // The new plate jumps to the button's state: else Send's plate stays in its disabled item (window 42c).
        final String plate = ChatPinsTest.bare(ChatPinsTest.body(helper, "private static void applyPlate("));
        assertTrue(plate.contains("if(Boolean.TRUE.equals(button.getTag(R.id.air_mic_plate))){"
                                  + "button.setBackgroundResource("
                                  + "sendMode?AirChatPanel.SEND_PLATE:AirChatPanel.MIC_PLATE);"
                                  + "finalDrawableplate=button.getBackground();"
                                  + "if(plate!=null){plate.jumpToCurrentState();}}"));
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

    /**
     * Send shows its paper plane on its plate (task 42, review 22.12.2026: on the other phone a build of the compact
     * composer drew Send as a plain disc of the action colour, the glyph gone, and the pictures its tests compare with
     * were taken from that build). The button turns as the composer turns it: the tags the panels put on it,
     * ChatInputBarHelper.resetMicSendIcon and updateMicSendIcon with the motion off, the icons of AirChatPanel; in the
     * tokens' light and dark colours, left to right and right to left, drawn on the composer's ground. Inside Send's
     * plate the glyph's strokes stand off the plate by 3:1 at least over a share of its 22, in the on-accent colour,
     * mirrored right to left; the microphone, before Send and after it, and the paperclip stand bare on the ground in
     * ink-2. The unit tests have no resources of the app: each drawable is a stand-in made from its file (a glyph's
     * paths, strokes and tint, a plate's colour and its 6 in from the sides), and a string is its name.
     */
    @Test
    public void send_shows_its_glyph_on_the_plate_and_the_microphone_and_the_paperclip_stand_bare()
    {
        final Context app = ApplicationProvider.getApplicationContext();
        app.getApplicationInfo().flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
        BubbleRows.motion(false);
        try
        {
            for (final boolean dark : new boolean[]{false, true})
            {
                final Context context = new Kit(app, dark);
                final int ground = BubbleTokens.color("kq_surface", dark);
                final int ink2 = BubbleTokens.color("kq_ink_2", dark);
                boolean[] leftToRight = null;
                for (final boolean rtl : new boolean[]{false, true})
                {
                    final String look = (dark ? "dark" : "light") + (rtl ? ", right to left" : "");
                    // The paperclip as its layout gives it: its tint (air_icon_button_tint) and its glyph.
                    final ImageButton clip = button(context, rtl);
                    ImageViewCompat.setImageTintList(clip, colours("color/air_icon_button_tint.xml", dark));
                    clip.setImageDrawable(ContextCompat.getDrawable(context, R.drawable.kq_ic_paperclip));
                    bare(look + ": the paperclip", draw(clip, ground), ground, ink2);

                    // The microphone and Send as AirChatPanel and AirGroupPanel tag the button (bareTint gives the
                    // paperclip's tint).
                    final ImageButton micSend = button(context, rtl);
                    micSend.setTag(R.id.air_mic_tint, colours("color/air_icon_button_tint.xml", dark));
                    micSend.setTag(R.id.air_mic_plate, Boolean.TRUE);
                    final Drawable mic = AirChatPanel.micIcon(context);
                    ChatInputBarHelper.resetMicSendIcon(micSend, mic);
                    bare(look + ": the microphone", draw(micSend, ground), ground, ink2);

                    ChatInputBarHelper.updateMicSendIcon(micSend, mic, AirChatPanel.sendIcon(context), true);
                    assertTrue(look, ChatInputBarHelper.isSendMode(micSend));
                    final boolean[] glyph = onPlate(look + ": Send", draw(micSend, ground), ground,
                                                    BubbleTokens.color("kq_accent", dark),
                                                    BubbleTokens.color("kq_on_accent", dark));
                    if (leftToRight == null)
                    {
                        leftToRight = glyph;
                    }
                    else
                    {
                        mirrored(look + ": Send", leftToRight, glyph);
                    }

                    ChatInputBarHelper.updateMicSendIcon(micSend, mic, AirChatPanel.sendIcon(context), false);
                    bare(look + ": the microphone after Send", draw(micSend, ground), ground, ink2);

                    // The field typed in again: Send on its plate again.
                    ChatInputBarHelper.updateMicSendIcon(micSend, mic, AirChatPanel.sendIcon(context), true);
                    same(look + ": Send again", glyph,
                         onPlate(look + ": Send again", draw(micSend, ground), ground,
                                 BubbleTokens.color("kq_accent", dark), BubbleTokens.color("kq_on_accent", dark)));
                }
            }
        }
        finally
        {
            BubbleRows.motion(true);
        }
    }

    /** A composer's button as the layouts and AirChatPanel.styleComposer make it: 48, its glyph the kit's 22. */
    private static ImageButton button(final Context context, final boolean rtl)
    {
        final ImageButton button = new ImageButton(context);
        button.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        button.setBackgroundResource(R.drawable.air_bg_composer_button);
        final int inset = Math.round((BubbleTokens.dimension("kq_size_target_android")
                                      - BubbleTokens.dimension("kq_size_icon_composer")) / 2);
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        button.setPaddingRelative(inset, inset, inset, inset);
        return button;
    }

    /** The button laid out in its 48 and drawn SCALE times over on the composer's ground. */
    private static Bitmap draw(final ImageButton button, final int ground)
    {
        final int side = Math.round(BubbleTokens.dimension("kq_size_target_android"));
        final int exactly = View.MeasureSpec.makeMeasureSpec(side, View.MeasureSpec.EXACTLY);
        button.measure(exactly, exactly);
        button.layout(0, 0, side, side);
        final Bitmap drawn = Bitmap.createBitmap(side * SCALE, side * SCALE, Bitmap.Config.ARGB_8888);
        final Canvas canvas = new Canvas(drawn);
        canvas.drawColor(ground);
        canvas.scale(SCALE, SCALE);
        button.draw(canvas);
        return drawn;
    }

    /** A bare glyph: no plate under it, its strokes off the ground by 3:1 over a share of its 22, in its tint. */
    private static void bare(final String look, final Bitmap drawn, final int ground, final int ink)
    {
        final int centre = drawn.getWidth() / 2;
        final int radius = Math.round(BubbleTokens.dimension("kq_size_control") / 2) * SCALE;
        // Where the 36 of a plate would be, above the glyph's 22: the ground.
        assertNear(look + ": no plate under it", ground, drawn.getPixel(centre, centre - radius + 2 * SCALE));
        final Strokes strokes = new Strokes(drawn, ground);
        assertTrue(look + ": the glyph stands off the ground by 3:1 over " + strokes + " of its 22",
                   strokes.share() >= GLYPH_SHARE);
        assertNear(look + ": the glyph's colour", ink, strokes.colour);
    }

    /**
     * Send: the plate of the action colour 36 across with the ground round it, and the glyph on it off the plate by 3:1
     * over a share of its 22, in the on-colour. The glyph's strokes, to compare left to right with right to left.
     */
    private static boolean[] onPlate(final String look, final Bitmap drawn, final int ground, final int plate,
                                     final int ink)
    {
        final int centre = drawn.getWidth() / 2;
        final int radius = Math.round(BubbleTokens.dimension("kq_size_control") / 2) * SCALE;
        assertNear(look + ": the plate", plate, drawn.getPixel(centre, centre - radius + 2 * SCALE));
        assertNear(look + ": the ground round the plate", ground, drawn.getPixel(centre, centre - radius - 2 * SCALE));
        final Strokes strokes = new Strokes(drawn, plate);
        assertTrue(look + ": the glyph stands off the plate by 3:1 over " + strokes + " of its 22",
                   strokes.share() >= GLYPH_SHARE);
        assertNear(look + ": the glyph's colour", ink, strokes.colour);
        return strokes.mask;
    }

    /** Right to left the paper plane points the other way: its strokes are those left to right, mirrored. */
    private static void mirrored(final String look, final boolean[] leftToRight, final boolean[] rightToLeft)
    {
        final int box = (int) Math.round(Math.sqrt(leftToRight.length));
        int strokes = 0;
        int asMirrored = 0;
        int asBefore = 0;
        for (int y = 0; y < box; y++)
        {
            for (int x = 0; x < box; x++)
            {
                if (leftToRight[y * box + x])
                {
                    strokes++;
                    asMirrored += rightToLeft[y * box + box - 1 - x] ? 1 : 0;
                    asBefore += rightToLeft[y * box + x] ? 1 : 0;
                }
            }
        }
        assertTrue(look + ": mirrored, " + asMirrored + " of " + strokes, asMirrored >= strokes * 0.9);
        assertTrue(look + ": not as left to right, " + asBefore + " of " + strokes, asBefore <= strokes * 0.7);
    }

    /** The glyph drawn again the same way: its strokes where they were. */
    private static void same(final String look, final boolean[] before, final boolean[] again)
    {
        int strokes = 0;
        int kept = 0;
        for (int i = 0; i < before.length; i++)
        {
            if (before[i])
            {
                strokes++;
                kept += again[i] ? 1 : 0;
            }
        }
        assertTrue(look + ": the glyph as before, " + kept + " of " + strokes, kept >= strokes * 0.9);
    }

    private static void assertNear(final String what, final int expected, final int actual)
    {
        final boolean near = Math.abs(Color.red(expected) - Color.red(actual)) <= 2
                             && Math.abs(Color.green(expected) - Color.green(actual)) <= 2
                             && Math.abs(Color.blue(expected) - Color.blue(actual)) <= 2;
        assertTrue(String.format(Locale.ROOT, "%s: #%06X, not #%06X", what, actual & 0xFFFFFF, expected & 0xFFFFFF),
                   near);
    }

    /** The pixels of the glyph's 22 in the middle of a drawn button that stand off what is under them by 3:1. */
    private static final class Strokes
    {
        final boolean[] mask;
        int count;
        /** The colour most of them have: the strokes' own, where they cover their pixels whole. */
        int colour;

        Strokes(final Bitmap drawn, final int under)
        {
            final int box = Math.round(BubbleTokens.dimension("kq_size_icon_composer")) * SCALE;
            final int left = (drawn.getWidth() - box) / 2;
            final int top = (drawn.getHeight() - box) / 2;
            mask = new boolean[box * box];
            final Map<Integer, Integer> colours = new HashMap<>();
            for (int y = 0; y < box; y++)
            {
                for (int x = 0; x < box; x++)
                {
                    final int pixel = drawn.getPixel(left + x, top + y);
                    if (CropBarInkTest.contrast(pixel & 0xFFFFFF, under & 0xFFFFFF) >= GLYPH_CONTRAST)
                    {
                        mask[y * box + x] = true;
                        count++;
                        final Integer seen = colours.get(pixel);
                        colours.put(pixel, seen == null ? 1 : seen + 1);
                    }
                }
            }
            int most = 0;
            for (final Map.Entry<Integer, Integer> entry : colours.entrySet())
            {
                if (entry.getValue() > most)
                {
                    most = entry.getValue();
                    colour = entry.getKey();
                }
            }
        }

        double share()
        {
            return (double) count / mask.length;
        }

        @Override
        public String toString()
        {
            return String.format(Locale.ROOT, "%.3f", share());
        }
    }

    // ---- the app's drawables, colours and strings as the unit tests can have them ----

    /**
     * The tokens' colours of one theme (BubbleTokens, 1dp to 1px), a stand-in made from its file for each drawable of
     * the app, and its name for each string of the app.
     */
    private static final class Kit extends ContextWrapper
    {
        private final Resources resources;

        Kit(final Context base, final boolean dark)
        {
            super(base);
            final Resources real = base.getResources();
            resources = new Resources(real.getAssets(), real.getDisplayMetrics(), real.getConfiguration())
            {
                @Override
                public int getColor(final int id, @Nullable final Theme theme)
                {
                    final String name = BubbleTokens.colorName(id);
                    return name == null ? super.getColor(id, theme) : BubbleTokens.color(name, dark);
                }

                @Override
                public Drawable getDrawable(final int id, @Nullable final Theme theme)
                {
                    final String name = BubbleTokens.name(R.drawable.class, id);
                    return name == null ? super.getDrawable(id, theme) : standIn("drawable/" + name + ".xml", dark);
                }

                @NonNull
                @Override
                public CharSequence getText(final int id)
                {
                    final String name = BubbleTokens.name(R.string.class, id);
                    return name == null ? super.getText(id) : name;
                }

                @NonNull
                @Override
                public String getString(final int id)
                {
                    return getText(id).toString();
                }
            };
        }

        @Override
        public Resources getResources()
        {
            return resources;
        }
    }

    /** A stand-in for a drawable of the app (res/drawable): its vector, layers, state at rest, shape or colour. */
    private static Drawable standIn(final String file, final boolean dark)
    {
        return standIn(PresenceInTitleTest.xml(RES + file).getDocumentElement(), dark);
    }

    private static Drawable standIn(final Element element, final boolean dark)
    {
        switch (element.getTagName())
        {
            case "vector":
                return new Glyph(element, dark);
            case "layer-list":
            {
                final List<Element> items = children(element);
                final Drawable[] layers = new Drawable[items.size()];
                for (int i = 0; i < layers.length; i++)
                {
                    layers[i] = ofItem(items.get(i), dark);
                }
                final LayerDrawable list = new LayerDrawable(layers);
                for (int i = 0; i < layers.length; i++)
                {
                    final Element item = items.get(i);
                    list.setLayerInset(i, inset(item, "left"), inset(item, "top"), inset(item, "right"),
                                       inset(item, "bottom"));
                }
                return list;
            }
            case "selector":
            {
                // The framework's own list, each item with its states, and the fades the file gives: a new one starts
                // in the item the empty state picks (the disabled plate of air_bg_accent_round) and fades out of it
                // as on a phone, where Send's plate once stayed in it (window 42c, 22.12.2026).
                final StateListDrawable list = new StateListDrawable();
                list.setEnterFadeDuration(duration(element.getAttribute("android:enterFadeDuration")));
                list.setExitFadeDuration(duration(element.getAttribute("android:exitFadeDuration")));
                for (final Element item : children(element))
                {
                    list.addState(states(item), ofItem(item, dark));
                }
                return list;
            }
            case "shape":
            {
                final GradientDrawable shape = new GradientDrawable();
                shape.setShape("oval".equals(element.getAttribute("android:shape")) ? GradientDrawable.OVAL
                                                                                     : GradientDrawable.RECTANGLE);
                for (final Element part : children(element))
                {
                    if ("solid".equals(part.getTagName()))
                    {
                        shape.setColor(colour(part.getAttribute("android:color"), dark));
                    }
                    else if ("stroke".equals(part.getTagName()))
                    {
                        shape.setStroke(inset(part, "width"), colour(part.getAttribute("android:color"), dark));
                    }
                }
                return shape;
            }
            case "color":
                return new ColorDrawable(colour(element.getAttribute("android:color"), dark));
            default:
                throw new AssertionError("no stand-in for a drawable of " + element.getTagName());
        }
    }

    private static Drawable ofItem(final Element item, final boolean dark)
    {
        final String reference = item.getAttribute("android:drawable");
        if (reference.startsWith("@drawable/"))
        {
            return standIn("drawable/" + reference.substring("@drawable/".length()) + ".xml", dark);
        }
        final List<Element> inline = children(item);
        assertEquals(item.toString(), 1, inline.size());
        return standIn(inline.get(0), dark);
    }

    private static int inset(final Element item, final String side)
    {
        final String value = item.getAttribute("android:" + side);
        return value.isEmpty() ? 0 : Math.round(BubbleTokens.dimension(value.substring("@dimen/".length())));
    }

    /** A time of the files in ms: none, a number or a token's (@integer/kq_dur_tap). */
    private static int duration(final String value)
    {
        if (value.isEmpty())
        {
            return 0;
        }
        if (value.startsWith("@integer/"))
        {
            final String time = BubbleTokens.values("values/kq_dimens.xml").get(value.substring("@integer/".length()));
            if (time == null)
            {
                throw new AssertionError("no time " + value);
            }
            return Integer.parseInt(time);
        }
        return Integer.parseInt(value);
    }

    /** The states an item of a list asks for: android.R.attr.state_x where it is "true", its negative where "false". */
    private static int[] states(final Element item)
    {
        final List<Integer> state = new ArrayList<>();
        final NamedNodeMap attributes = item.getAttributes();
        for (int a = 0; a < attributes.getLength(); a++)
        {
            final String name = attributes.item(a).getNodeName();
            if (name.startsWith("android:state_"))
            {
                try
                {
                    final int attribute = android.R.attr.class.getField(name.substring("android:".length()))
                                                               .getInt(null);
                    state.add("true".equals(attributes.item(a).getNodeValue()) ? attribute : -attribute);
                }
                catch (ReflectiveOperationException e)
                {
                    throw new AssertionError(name, e);
                }
            }
        }
        final int[] set = new int[state.size()];
        for (int s = 0; s < set.length; s++)
        {
            set[s] = state.get(s);
        }
        return set;
    }

    /** A colour list of the app (res/color): its items' states and the tokens of their colours. */
    private static ColorStateList colours(final String file, final boolean dark)
    {
        final List<Element> items = children(PresenceInTitleTest.xml(RES + file).getDocumentElement());
        final int[][] states = new int[items.size()][];
        final int[] values = new int[items.size()];
        for (int i = 0; i < items.size(); i++)
        {
            states[i] = states(items.get(i));
            values[i] = colour(items.get(i).getAttribute("android:color"), dark);
        }
        return new ColorStateList(states, values);
    }

    /** A colour as the app's files write it: a theme attribute of the tokens (?attr/kqInk2 is kq_ink_2) or a value. */
    private static int colour(final String value, final boolean dark)
    {
        if (value.startsWith("?attr/"))
        {
            return BubbleTokens.color(value.substring("?attr/".length()).replaceAll("([a-z])([A-Z0-9])", "$1_$2")
                                           .toLowerCase(Locale.ROOT), dark);
        }
        if ("@android:color/transparent".equals(value))
        {
            return Color.TRANSPARENT;
        }
        if (value.startsWith("#"))
        {
            return Color.parseColor(value);
        }
        throw new AssertionError("a colour the stand-ins do not read: " + value);
    }

    /**
     * A stand-in for a glyph of the kit (a vector): its paths from the file, arcs and all, stroked or filled in their
     * colours; the vector's own tint until the image's tint replaces or clears it, and a colour filter over either, as
     * VectorDrawable draws; mirrored right to left when asked. Its constant state holds no colour filter, as a
     * vector's: a LayerDrawable mutated makes its layers again from it.
     */
    private static final class Glyph extends Drawable
    {
        private final Element vector;
        private final boolean dark;
        @Nullable
        private ColorStateList tint;
        @Nullable
        private ColorFilter filter;
        private boolean mirrored;

        Glyph(final Element vector, final boolean dark)
        {
            this.vector = vector;
            this.dark = dark;
            final String own = vector.getAttribute("android:tint");
            tint = own.isEmpty() ? null : ColorStateList.valueOf(colour(own, dark));
        }

        @Override
        public void draw(@NonNull final Canvas canvas)
        {
            final Rect bounds = getBounds();
            final float viewport = Float.parseFloat(vector.getAttribute("android:viewportWidth"));
            final ColorFilter applied = filter != null ? filter : tint == null ? null
                    : new PorterDuffColorFilter(tint.getColorForState(getState(), tint.getDefaultColor()),
                                                PorterDuff.Mode.SRC_IN);
            final int saved = canvas.save();
            canvas.translate(bounds.left, bounds.top);
            if (mirrored && getLayoutDirection() == View.LAYOUT_DIRECTION_RTL)
            {
                canvas.translate(bounds.width(), 0f);
                canvas.scale(-1f, 1f);
            }
            canvas.scale(bounds.width() / viewport, bounds.height() / viewport);
            for (final Element part : children(vector))
            {
                final Path path = path(part.getAttribute("android:pathData"));
                final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
                paint.setColorFilter(applied);
                if (!part.getAttribute("android:fillColor").isEmpty())
                {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(colour(part.getAttribute("android:fillColor"), dark));
                    canvas.drawPath(path, paint);
                }
                if (!part.getAttribute("android:strokeColor").isEmpty())
                {
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(Float.parseFloat(part.getAttribute("android:strokeWidth")));
                    paint.setStrokeCap("round".equals(part.getAttribute("android:strokeLineCap")) ? Paint.Cap.ROUND
                                                                                                  : Paint.Cap.BUTT);
                    paint.setStrokeJoin("round".equals(part.getAttribute("android:strokeLineJoin")) ? Paint.Join.ROUND
                                                                                                    : Paint.Join.MITER);
                    paint.setColor(colour(part.getAttribute("android:strokeColor"), dark));
                    canvas.drawPath(path, paint);
                }
            }
            canvas.restoreToCount(saved);
        }

        @Override
        public void setTintList(@Nullable final ColorStateList tint)
        {
            this.tint = tint;
            invalidateSelf();
        }

        @Override
        public void setColorFilter(@Nullable final ColorFilter filter)
        {
            this.filter = filter;
            invalidateSelf();
        }

        @Nullable
        @Override
        public ColorFilter getColorFilter()
        {
            return filter;
        }

        @Override
        public void setAutoMirrored(final boolean mirrored)
        {
            this.mirrored = mirrored;
        }

        @Override
        public boolean isAutoMirrored()
        {
            return mirrored;
        }

        @Override
        public boolean isStateful()
        {
            return tint != null && tint.isStateful();
        }

        @Override
        protected boolean onStateChange(@NonNull final int[] state)
        {
            return isStateful();
        }

        @Override
        public int getIntrinsicWidth()
        {
            return Math.round(Float.parseFloat(vector.getAttribute("android:width").replaceAll("[a-z]+$", "")));
        }

        @Override
        public int getIntrinsicHeight()
        {
            return Math.round(Float.parseFloat(vector.getAttribute("android:height").replaceAll("[a-z]+$", "")));
        }

        @Override
        public void setAlpha(final int alpha)
        {
        }

        @Override
        public int getOpacity()
        {
            return PixelFormat.TRANSLUCENT;
        }

        @Override
        public ConstantState getConstantState()
        {
            final ColorStateList keptTint = tint;
            final boolean keptMirrored = mirrored;
            return new ConstantState()
            {
                @NonNull
                @Override
                public Drawable newDrawable()
                {
                    final Glyph again = new Glyph(vector, dark);
                    again.tint = keptTint;
                    again.mirrored = keptMirrored;
                    return again;
                }

                @Override
                public int getChangingConfigurations()
                {
                    return 0;
                }
            };
        }
    }

    private static final Pattern PATH_TOKEN = Pattern.compile("[MmLlHhVvAaZz]|-?(?:\\d+\\.?\\d*|\\.\\d+)");

    /** A path of a vector's pathData: M, L, H, V, A (round, not turned) and Z, absolute and relative, as the kit's. */
    private static Path path(final String data)
    {
        final List<String> tokens = new ArrayList<>();
        final Matcher matcher = PATH_TOKEN.matcher(data);
        while (matcher.find())
        {
            tokens.add(matcher.group());
        }
        final Path path = new Path();
        float x = 0f;
        float y = 0f;
        float startX = 0f;
        float startY = 0f;
        char command = 'M';
        int i = 0;
        while (i < tokens.size())
        {
            final String token = tokens.get(i);
            if (Character.isLetter(token.charAt(0)))
            {
                command = token.charAt(0);
                i++;
                if (Character.toUpperCase(command) == 'Z')
                {
                    path.close();
                    x = startX;
                    y = startY;
                }
                continue;
            }
            final boolean relative = Character.isLowerCase(command);
            final float dx = relative ? x : 0f;
            final float dy = relative ? y : 0f;
            switch (Character.toUpperCase(command))
            {
                case 'M':
                    x = dx + Float.parseFloat(token);
                    y = dy + Float.parseFloat(tokens.get(i + 1));
                    path.moveTo(x, y);
                    startX = x;
                    startY = y;
                    i += 2;
                    // Pairs after a move are lines.
                    command = relative ? 'l' : 'L';
                    break;
                case 'L':
                    x = dx + Float.parseFloat(token);
                    y = dy + Float.parseFloat(tokens.get(i + 1));
                    path.lineTo(x, y);
                    i += 2;
                    break;
                case 'H':
                    x = dx + Float.parseFloat(token);
                    path.lineTo(x, y);
                    i += 1;
                    break;
                case 'V':
                    y = dy + Float.parseFloat(token);
                    path.lineTo(x, y);
                    i += 1;
                    break;
                case 'A':
                {
                    final float radius = Float.parseFloat(token);
                    assertEquals("a round arc", radius, Float.parseFloat(tokens.get(i + 1)), 0f);
                    assertEquals("an arc not turned", 0f, Float.parseFloat(tokens.get(i + 2)), 0f);
                    final boolean large = !"0".equals(tokens.get(i + 3));
                    final boolean sweep = !"0".equals(tokens.get(i + 4));
                    final float toX = dx + Float.parseFloat(tokens.get(i + 5));
                    final float toY = dy + Float.parseFloat(tokens.get(i + 6));
                    arc(path, x, y, radius, large, sweep, toX, toY);
                    x = toX;
                    y = toY;
                    i += 7;
                    break;
                }
                default:
                    throw new AssertionError("a command of a path the stand-in does not draw: " + command);
            }
        }
        return path;
    }

    /** An arc of a circle from (x1, y1) to (x2, y2), from its ends to its centre (SVG 1.1, F.6.5, no rotation). */
    private static void arc(final Path path, final float x1, final float y1, final float r, final boolean large,
                            final boolean sweep, final float x2, final float y2)
    {
        final double hx = (x1 - x2) / 2.0;
        final double hy = (y1 - y2) / 2.0;
        final double half = hx * hx + hy * hy;
        if (half == 0)
        {
            return;
        }
        final double radius = Math.max(r, Math.sqrt(half));
        final double root = (large == sweep ? -1 : 1) * Math.sqrt(Math.max(0, (radius * radius - half) / half));
        final double cx = root * hy + (x1 + x2) / 2.0;
        final double cy = -root * hx + (y1 + y2) / 2.0;
        final double start = Math.atan2(y1 - cy, x1 - cx);
        double extent = Math.atan2(y2 - cy, x2 - cx) - start;
        if (sweep && extent < 0)
        {
            extent += 2 * Math.PI;
        }
        else if (!sweep && extent > 0)
        {
            extent -= 2 * Math.PI;
        }
        final RectF circle = new RectF((float) (cx - radius), (float) (cy - radius), (float) (cx + radius),
                                       (float) (cy + radius));
        path.arcTo(circle, (float) Math.toDegrees(start), (float) Math.toDegrees(extent), false);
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
