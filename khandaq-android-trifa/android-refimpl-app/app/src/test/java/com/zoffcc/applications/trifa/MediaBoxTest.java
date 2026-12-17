package com.zoffcc.applications.trifa;

import android.content.Context;
import android.media.MediaMetadataRetriever;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowMediaMetadataRetriever;
import org.robolectric.shadows.util.DataSource;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.function.Supplier;

import androidx.test.core.app.ApplicationProvider;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #170 and #177, docs/MEDIA-BOX.md): the box of a photo or a video alone in its bubble on Android
 * against every case of tools/media-box/media_box_vectors.json, as iOS's MediaBoxTests and the desktop's
 * test_airmediabox read them: its size (MediaBox, as AirFileEntry sizes it; before its bytes by the shape of its kind),
 * its size in a narrower bubble, the bubble and the caption under it (version 2: the picture 4 in from its bubble, the
 * caption 10 in; an AirEntryMetaLayout laid out in an AirBubbleLayout, its caption with the margins of
 * AirFileEntry.captionMargins); and the shape of a video read from its header, which it took at 16:9 whatever it was.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MediaBoxTest
{
    private static final String VECTORS = "../../../tools/media-box/media_box_vectors.json";
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private final Supplier<MediaMetadataRetriever> keptRetrievers = VideoPreview.retrievers;

    @After
    public void tearDown()
    {
        ShadowMediaMetadataRetriever.reset();
        VideoPreview.retrievers = keptRetrievers;
    }

    private static JsonObject vectors() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue(file.getAbsolutePath() + " is read", file.isFile());
        return JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                         .getAsJsonObject();
    }

    private static int[] pair(final JsonElement element)
    {
        final JsonArray two = element.getAsJsonArray();
        assertEquals(2, two.size());
        return new int[]{two.get(0).getAsInt(), two.get(1).getAsInt()};
    }

    private static float shapeOf(final int[] pair)
    {
        return ((float) pair[0]) / pair[1];
    }

    @Test
    public void the_numbers_are_the_contracts() throws Exception
    {
        final Context context = ApplicationProvider.getApplicationContext();
        final JsonObject v = vectors();
        assertEquals(v.get("widest").getAsInt(), MediaBox.WIDEST_DP);
        assertEquals(v.get("highest").getAsInt(), MediaBox.HIGHEST_DP);
        assertEquals(shapeOf(pair(v.get("narrowestShape"))), MediaBox.NARROWEST_SHAPE, 0f);
        assertEquals(shapeOf(pair(v.get("widestShape"))), MediaBox.WIDEST_SHAPE, 0f);
        // A picture of no known shape yet takes the shape of its kind (docs/LARGE-FILES.md 11.1).
        final JsonObject unknown = v.getAsJsonObject("unknownShape");
        assertEquals(shapeOf(pair(unknown.get("photo"))),
                     LargeFileRules.boxBeforeShape(LargeFileRules.TheirFileKind.PHOTO), 0f);
        assertEquals(shapeOf(pair(unknown.get("video"))),
                     LargeFileRules.boxBeforeShape(LargeFileRules.TheirFileKind.VIDEO), 0f);
        // The paddings at the sides of a caption under a picture (AirFileEntry.captionMargins), in dp; px at the density
        // of the tests.
        assertEquals(1f, context.getResources().getDisplayMetrics().density, 0f);
        assertEquals(v.get("padding").getAsInt(), AirEntryMetaLayout.UNDER_PICTURE_SIDE_DP);
        assertEquals(v.get("padding").getAsInt(), BubbleTokens.dimension("kq_space_12"), 0f);
        // Version 2 (redesign v2): the picture's inset in its bubble, its corners and the caption's inset.
        assertEquals(2, v.get("version").getAsInt());
        assertEquals(v.get("inset").getAsInt(), AirBubbleLayout.PICTURE_INSET_DP);
        assertEquals(v.get("radius").getAsInt(), AirBubbleLayout.PICTURE_RADIUS_DP);
        assertEquals(v.get("captionInset").getAsInt(), AirEntryMetaLayout.INSET_PICTURE_SIDE_DP);
        assertFalse("Android draws every field", v.getAsJsonObject("pending").has("android"));
        // Beyond the shapes, the box of the nearer one.
        assertArrayEquals(new int[]{300, 400}, MediaBox.box(0.5f));
        assertArrayEquals(new int[]{300, 169}, MediaBox.box(4f));
    }

    @Test
    public void every_case_has_its_box_its_box_in_a_narrower_bubble_and_its_caption() throws Exception
    {
        final Context context = ApplicationProvider.getApplicationContext();
        final JsonArray cases = vectors().getAsJsonArray("cases");
        assertTrue(cases.size() >= 17);
        for (final JsonElement element : cases)
        {
            final JsonObject one = element.getAsJsonObject();
            final String name = one.get("name").getAsString();
            final int[] picture = pair(one.get("picture"));
            final boolean video = "video".equals(one.get("kind").getAsString());
            final float shape = picture[0] > 0 ? shapeOf(picture) : LargeFileRules.boxBeforeShape(
                    video ? LargeFileRules.TheirFileKind.VIDEO : LargeFileRules.TheirFileKind.PHOTO);
            final int widest = one.get("widest").getAsInt();
            final JsonObject expect = one.getAsJsonObject("expect");
            final int[] box = MediaBox.box(shape);

            // The frame of the entry: the picture from edge to edge, a caption under it as AirFileEntry has it.
            final View pictureView = new View(context);
            final TextView caption = new TextView(context);
            caption.setText(name);
            final LinearLayout body = new LinearLayout(context);
            body.setOrientation(LinearLayout.VERTICAL);
            body.addView(pictureView, new LinearLayout.LayoutParams(box[0], box[1]));
            // The margins AirFileEntry.captionMargins gives a caption under a picture: 10 from the bubble's edge, in
            // the frame the bubble sets 4 in.
            final int side = AirEntryMetaLayout.INSET_PICTURE_SIDE_DP - AirBubbleLayout.PICTURE_INSET_DP;
            final LinearLayout.LayoutParams under = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                                  ViewGroup.LayoutParams.WRAP_CONTENT);
            under.setMarginStart(side);
            under.setMarginEnd(side);
            body.addView(caption, under);
            final AirEntryMetaLayout frame = new AirEntryMetaLayout(context);
            frame.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                              ViewGroup.LayoutParams.WRAP_CONTENT));
            final TextView time = new TextView(context);
            time.setId(R.id.date_time);
            time.setText("12:34");
            frame.addView(time, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                              ViewGroup.LayoutParams.WRAP_CONTENT));
            frame.setPicture(pictureView, box[0], box[1]);
            frame.setTailText(caption);
            // In its bubble, as a row lays it out: `widest` is how wide the box may be, the bubble's two insets more.
            final AirBubbleLayout bubble = new AirBubbleLayout(context);
            bubble.setLook(AirBubbleLayout.Kind.BUBBLE, 0xFFFFFFFF, 0xFFDDE3E1, 0xFFEDF3F1, 0x420A0C10);
            bubble.addView(frame, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                ViewGroup.LayoutParams.WRAP_CONTENT));
            bubble.measure(View.MeasureSpec.makeMeasureSpec(widest + 2 * AirBubbleLayout.PICTURE_INSET_DP,
                                                            View.MeasureSpec.AT_MOST),
                           View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            bubble.layout(0, 0, bubble.getMeasuredWidth(), bubble.getMeasuredHeight());

            assertArrayEquals(name, pair(expect.get("box")),
                              new int[]{pictureView.getWidth(), pictureView.getHeight()});
            assertEquals(name, expect.get("bubble").getAsInt(), bubble.getWidth());
            assertEquals(name, expect.get("caption").getAsInt(), caption.getWidth());
            assertEquals(name, AirEntryMetaLayout.INSET_PICTURE_SIDE_DP, frame.getLeft() + body.getLeft()
                                                                         + caption.getLeft());
        }
    }

    @Test
    public void a_video_has_the_shape_it_plays_at_upright_from_its_header()
    {
        final Context context = ApplicationProvider.getApplicationContext();
        VideoPreview.retrievers = MediaMetadataRetriever::new;
        final String upright = "/khandaq-test/upright.mp4";
        ShadowMediaMetadataRetriever.addMetadata(DataSource.toDataSource(upright),
                                                 MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH, "1920");
        ShadowMediaMetadataRetriever.addMetadata(DataSource.toDataSource(upright),
                                                 MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT, "1080");
        ShadowMediaMetadataRetriever.addMetadata(DataSource.toDataSource(upright),
                                                 MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION, "90");
        assertArrayEquals(new int[]{1080, 1920}, VideoPreview.uprightSize(context, upright));
        // Held upright, it takes the box of 3:4, its middle.
        assertArrayEquals(new int[]{300, 400}, MediaBox.box(1080f / 1920f));

        final String wide = "/khandaq-test/wide.mp4";
        ShadowMediaMetadataRetriever.addMetadata(DataSource.toDataSource(wide),
                                                 MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH, "1280");
        ShadowMediaMetadataRetriever.addMetadata(DataSource.toDataSource(wide),
                                                 MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT, "720");
        assertArrayEquals(new int[]{1280, 720}, VideoPreview.uprightSize(context, wide));

        // A file without a header has no size, and its box stays the box of its kind.
        assertNull(VideoPreview.uprightSize(context, "/khandaq-test/nothing.mp4"));
    }

    @Test
    public void the_entry_sizes_its_box_by_the_contract_and_reads_a_videos_shape_as_a_photos() throws Exception
    {
        final String entry = new String(Files.readAllBytes(new File(JAVA + "AirFileEntry.java").toPath()),
                                        StandardCharsets.UTF_8).replaceAll("\\s+", "");
        assertTrue(entry.contains("finalint[]dp=MediaBox.box(shape);"));
        // A caption under a picture stands 10 from the bubble's edge (INSET_PICTURE_SIDE_DP): since the redesign v2 the
        // frame of a picture stands kq_space_4 in from it (AirBubbleLayout).
        assertTrue(entry.contains("finalintside=pictured?res.getDimensionPixelSize(R.dimen.kq_space_10)"
                                  + "-res.getDimensionPixelSize(R.dimen.kq_space_4):0;"));
        assertTrue(entry.contains("read=video?readVideoAspect(app,key):readAspect(app,key);"));
        assertTrue(entry.contains("finalint[]size=VideoPreview.uprightSize(context,path);"));
        // A video no longer stays at the shape of its kind.
        assertFalse(entry.contains("if(e.video||key.isEmpty()||!READING.add(key))"));
    }
}
