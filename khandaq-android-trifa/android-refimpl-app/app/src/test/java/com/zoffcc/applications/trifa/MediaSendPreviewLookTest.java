package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import javax.xml.parsers.DocumentBuilderFactory;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C05 preview): the look of the preview of what goes, as the kit's preview draws it, on the media
 * ground in both themes. The top bar: close X, "n / N", Edit and Remove in fixed white. The bottom on the media shade:
 * the strip's thumbnails rounded, the one on screen ringed in the action colour, a video with its length on the media
 * plate (read once, off the main thread, shown without loading the picture again), the round Add; Group as a check
 * row; the caption pill with the emoji button inside at its end; Send round in the action colour, as the composer's.
 * What the screen does stays: ids, handlers, the Group state, Send off past the caption's limit.
 */
public class MediaSendPreviewLookTest
{
    private static final String RES = "src/main/res/";
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static Document xml(final String path) throws Exception
    {
        final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        return factory.newDocumentBuilder().parse(new ByteArrayInputStream(read(path).getBytes(StandardCharsets.UTF_8)));
    }

    private static Element byId(final Document document, final String id)
    {
        final NodeList all = document.getElementsByTagName("*");
        for (int i = 0; i < all.getLength(); i++)
        {
            final Element element = (Element) all.item(i);
            if (("@+id/" + id).equals(element.getAttribute("android:id")))
            {
                return element;
            }
        }
        throw new AssertionError(id + " not found");
    }

    @Test
    public void the_top_bar_is_close_count_edit_and_remove_in_fixed_white() throws Exception
    {
        final Document screen = xml(RES + "layout/activity_media_send_preview.xml");
        final String[][] buttons = {{"media_preview_close", "@drawable/kq_ic_x", "@string/cancel"},
                                    {"media_preview_edit", "@drawable/kq_ic_pencil", "@string/media_send_edit_photo"},
                                    {"media_preview_remove", "@drawable/kq_ic_trash", "@string/album_remove_item"}};
        for (final String[] button : buttons)
        {
            final Element view = byId(screen, button[0]);
            assertEquals(button[0], button[1], view.getAttribute("android:src"));
            assertEquals(button[0], "?attr/kqFixedWhite", view.getAttribute("app:tint"));
            assertEquals(button[0], button[2], view.getAttribute("android:contentDescription"));
            assertEquals(button[0], "@dimen/kq_size_target_android", view.getAttribute("android:layout_width"));
            assertEquals(button[0], "@dimen/kq_size_target_android", view.getAttribute("android:layout_height"));
        }
        final Element counter = byId(screen, "media_preview_counter");
        assertEquals("@style/TextAppearance.KQ.Air.BodyStrong", counter.getAttribute("android:textAppearance"));
        assertEquals("?attr/kqFixedWhite", counter.getAttribute("android:textColor"));
        // No plate of its own any more: the bar stands on the media ground.
        assertEquals("", counter.getAttribute("android:background"));
    }

    @Test
    public void the_bottom_is_the_media_shade_with_the_caption_pill_and_the_round_send() throws Exception
    {
        final Document screen = xml(RES + "layout/activity_media_send_preview.xml");
        // The strip stands in its row, Move earlier and Move later at its sides (accessibility A-14, WCAG 2.5.7).
        final Element bottom = (Element) byId(screen, "media_preview_thumbs").getParentNode().getParentNode();
        assertEquals("?attr/kqMediaShade", bottom.getAttribute("android:background"));

        final Element caption = byId(screen, "media_preview_caption");
        final Element pill = (Element) caption.getParentNode();
        assertEquals("@drawable/bg_media_caption_field", pill.getAttribute("android:background"));
        assertEquals("true", pill.getAttribute("android:addStatesFromChildren"));
        assertEquals("@null", caption.getAttribute("android:background"));
        assertEquals("@style/TextAppearance.KQ.Body", caption.getAttribute("android:textAppearance"));
        // The emoji button is inside the pill, after the field.
        final Element emoji = byId(screen, "media_preview_emoji");
        assertTrue(emoji.getParentNode() == pill);
        assertEquals("@drawable/kq_ic_smile", emoji.getAttribute("android:src"));
        final String field = read(RES + "drawable/bg_media_caption_field.xml");
        assertTrue(field.contains("<solid android:color=\"?attr/kqMediaControl\" />"));
        assertTrue(field.contains("<stroke android:width=\"@dimen/kq_stroke_focus\" android:color=\"?attr/kqAccent\" />"));
        assertTrue(field.contains("<corners android:radius=\"@dimen/kq_radius_composer\" />"));

        final Element send = byId(screen, "media_preview_send");
        // The plate of the composer's Send (task 42: 36 across in its 48 target) is this one, drawn smaller.
        assertEquals(AirChatPanel.SEND_PLATE, org.khandaq.messenger.R.drawable.air_bg_composer_send);
        assertTrue(read(RES + "drawable/air_bg_composer_send.xml")
                           .contains("android:drawable=\"@drawable/air_bg_accent_round\""));
        assertEquals("@drawable/air_bg_accent_round", send.getAttribute("android:background"));
        // DECISIONS-W1: the kit's Send of the preview on Android, the paper plane, mirrored right to left.
        assertEquals("@drawable/air_media_send", send.getAttribute("android:src"));
        final String plane = read(RES + "drawable/air_media_send.xml");
        assertTrue(plane.contains("android:autoMirrored=\"true\""));
        assertTrue(plane.contains("@drawable/kq_ic_send_horizontal"));
        // The strip in the middle, as the kit's.
        final Element strip = byId(screen, "media_preview_thumbs");
        assertEquals("wrap_content", strip.getAttribute("android:layout_width"));
        assertEquals("center_horizontal", strip.getAttribute("android:layout_gravity"));
        // "1 / N" for one item too.
        final String screenCode = read("src/main/java/com/zoffcc/applications/trifa/MediaSendPreviewActivity.java");
        assertTrue(!screenCode.contains("counterView.setVisibility((uris.size() > 1) ? View.VISIBLE : View.GONE);"));
        assertEquals("?attr/kqOnAccent", send.getAttribute("app:tint"));

        final Element group = byId(screen, "media_preview_group");
        assertEquals("androidx.appcompat.widget.AppCompatCheckBox", group.getTagName());
        assertEquals("?attr/kqAccent", group.getAttribute("app:buttonTint"));
        assertEquals("?attr/kqMediaDanger", byId(screen, "media_preview_caption_error").getAttribute("android:textColor"));

        final String activity = bare(read(JAVA + "MediaSendPreviewActivity.java"));
        assertTrue(activity.contains("privateCompoundButtongroupSwitch;"));
        assertTrue(activity.contains("emojiButton.setImageDrawable(AirChatPanel.emojiGlyph(this,true));"));
        assertTrue(activity.contains("emojiButton.setImageDrawable(AirChatPanel.emojiGlyph(this,false));"));
        assertFalse(activity.contains("IconicsDrawable"));
    }

    @Test
    public void the_length_shows_where_it_fits_the_tile_and_the_glyph_alone_where_it_does_not()
    {
        // A 56 tile at 2.625 px a dp: 147 px. "0:38" at 12sp is about 60 px; the glyph 32, gap 5, sides 21, margins 10.
        assertTrue(MediaSendPreviewHelper.lengthPlateFits(60f, 32, 5, 21, 10, 147));
        // At 200 % text the words and the glyph double: no room, the glyph alone (TalkBack says the length).
        assertFalse(MediaSendPreviewHelper.lengthPlateFits(120f, 64, 5, 21, 10, 147));
        // An hour-long video at the normal size does not fit either.
        assertFalse(MediaSendPreviewHelper.lengthPlateFits(100f, 32, 5, 21, 10, 147));
        // Exactly the tile fits; a tile not measured takes no text.
        assertTrue(MediaSendPreviewHelper.lengthPlateFits(79f, 32, 5, 21, 10, 147));
        assertFalse(MediaSendPreviewHelper.lengthPlateFits(10f, 0, 0, 0, 0, 0));
    }

    @Test
    public void a_thumbnail_is_rounded_ringed_when_on_screen_and_a_video_says_its_length() throws Exception
    {
        final Document thumb = xml(RES + "layout/item_media_send_preview_thumb.xml");
        assertEquals("@drawable/air_bg_media_thumb", thumb.getDocumentElement().getAttribute("android:background"));
        assertEquals("@drawable/air_media_thumb_ring",
                     byId(thumb, "media_preview_thumb_selected").getAttribute("android:background"));
        assertTrue(read(RES + "drawable/air_media_thumb_ring.xml").contains("android:color=\"?attr/kqAccent\""));
        final Element length = byId(thumb, "media_preview_thumb_length");
        assertEquals("@drawable/air_bg_media_plate", length.getAttribute("android:background"));
        assertEquals("@drawable/air_media_length_play", length.getAttribute("android:drawableStart"));
        assertEquals("@style/TextAppearance.KQ.Time", length.getAttribute("android:textAppearance"));
        assertEquals("ltr", length.getAttribute("android:layoutDirection"));
        assertEquals("bottom|start", length.getAttribute("android:layout_gravity"));

        final String activity = read(JAVA + "MediaSendPreviewActivity.java");
        final String show = bare(body(activity, "private void showLength(final Holder holder, final int position)"));
        assertInOrder(show, "finalUriuri=items.get(position);",
                      "finalStringlabel=(known==null)?null:MediaAlbum.videoLength(known);",
                      "finalbooleanshown=(label!=null)&&lengthFits(plate,label,gap,holder.itemView);",
                      "plate.setText(shown?label:null);", "plate.setCompoundDrawablePadding(shown?gap:0);",
                      "describe(holder,position,MediaAlbumPlates.spoken(context.getString("
                      + "R.string.media_label_video),label,SpokenJoin.of(context)));",
                      "if((known!=null)||!reading.add(key)){return;}", "LENGTHS.execute(()->{",
                      "lengths.put(key,lengthOf(app,uri));", "activity.runOnUiThread(()->{",
                      "notifyItemChanged(at,PAYLOAD_LENGTH);");
        // A length read late changes the plate and the words only: the picture is not loaded again (and so a place
        // changed, accessibility A-14).
        final String payload = bare(body(activity, "@NonNull final List<Object> payloads)"));
        assertInOrder(payload, "if((payloads.contains(PAYLOAD_LENGTH)||payloads.contains(PAYLOAD_PLACE))",
                      "showPlace((Holder)viewHolder,position,", "return;}",
                      "super.onBindViewHolder(viewHolder,position,payloads);");
        assertTrue(bare(activity).contains("itemView.setClipToOutline(true);"));
        // A video's thumbnail says its length and then its place, in the full bind too (accessibility A-14).
        assertInOrder(bare(body(activity, "public void onBindViewHolder(@NonNull RecyclerView.ViewHolder viewHolder,")),
                      "showPlace(holder,position,isVideo);");
        assertInOrder(bare(body(activity, "private void showPlace(final Holder holder, final int position,")),
                      "if(isVideo){showLength(holder,position);}");
        assertNotNull(MediaAlbum.videoLength(38_000L));
        assertEquals("0:38", MediaAlbum.videoLength(38_000L));
    }
}
