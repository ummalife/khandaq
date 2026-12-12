package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 16, design/DESIGN.md "Colour"): the tone of a key and the tile without a photo against the vectors
 * every client shares ("tone_index" and "tile" in tools/appearance/theme_vectors.json, read from the repository), and
 * the placeholder pictures of the older screens (the profile, search, the members' drawer, the pick of one contact,
 * the older lists) drawn as that tile: the initials in the tone of the key on sunken inside a line, yours on-ink on
 * ink. KHANDAQ (parity APP-08, 12.12.2026): in its shape too, a square with rounded corners, the photos of those
 * screens cropped to it; they drew a circle until then.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class KqTileTest
{
    private static final String[] PEOPLE = {
            "7F3A91C05D2E8B4416A9C3E07D5F2B8164E0A3C9D7B25F1E8A4C6D0B3F9E2A71",
            "2C8E5F1A9B3D7046E2A8C5F19D3B7E604A2F8C1D5E9B3A7046C2E8F1A5D9B3E7",
            "9D1B7E3F5A2C8046B9E1D7F3A5C2084E6B1D9F7A3C5E2048D6B9F1E7A3C5D208",
            "4E6A2C8F0B5D7193E4A6C8F2B0D5E7193A4C6E8F2D0B5A7193E6C4A8F2B0D5E7",
            "B5D3F1A7C9E2064B8D5F3A1C7E9B2064D8F5A3C1E7B9D2046F8A5C3E1B7D9F20",
    };

    /** The one fill_drawer_peer_icon that draws; the others hand it their arguments. */
    private static final String DRAWER_ICON = "final boolean isSelf, @Nullable final String groupId)";

    private Context context;

    @Before
    public void setUp()
    {
        // The app's light colours (BubbleTokens): the light side of the "tile" vectors.
        context = BubbleTokens.context(ApplicationProvider.getApplicationContext(), 1f);
    }

    private static JsonObject side(final String scheme) throws IOException
    {
        for (final JsonElement element : KqContrastTest.vectors().getAsJsonArray("tile"))
        {
            final JsonObject side = element.getAsJsonObject();
            if (scheme.equals(side.get("scheme").getAsString()))
            {
                return side;
            }
        }
        throw new AssertionError("no " + scheme + " tile in the vectors");
    }

    private static int toneInk(final JsonObject side, final int index)
    {
        return KqContrastTest.argb(side.getAsJsonArray("tones").get(index).getAsJsonObject().get("ink").getAsString());
    }

    private static int hex(final JsonObject object, final String name)
    {
        return KqContrastTest.argb(object.get(name).getAsString());
    }

    @Test
    public void theToneOfAKeyIsThatOfTheVectors() throws IOException
    {
        final JsonArray cases = KqContrastTest.vectors().getAsJsonArray("tone_index");
        assertTrue(cases.size() >= 27);
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            final String key = c.get("key").getAsString();
            assertEquals(key, c.get("upper").getAsString(), key.toUpperCase(Locale.ROOT));
            assertEquals(key, c.get("index").getAsInt(), AirModel.Tone.index(key));
        }
    }

    @Test
    public void theColoursOfATileAreThoseOfTheVectors() throws IOException
    {
        for (final String scheme : new String[]{"light", "dark"})
        {
            final boolean dark = "dark".equals(scheme);
            final JsonObject side = side(scheme);
            final int ground = hex(side, "ground");
            assertEquals(scheme, ground, BubbleTokens.color("kq_sunken", dark));
            assertEquals(scheme, hex(side, "outline"), BubbleTokens.color("kq_line", dark));
            final JsonArray tones = side.getAsJsonArray("tones");
            assertEquals(AirModel.Tone.COUNT, tones.size());
            for (int i = 0; i < tones.size(); i++)
            {
                final JsonObject tone = tones.get(i).getAsJsonObject();
                final int ink = hex(tone, "ink");
                assertEquals(scheme + " tone " + (i + 1), ink, BubbleTokens.color("kq_tone_" + (i + 1), dark));
                final double ratio = KqContrast.contrast(ink, ground);
                assertEquals(scheme + " tone " + (i + 1), tone.get("ratio").getAsDouble(), ratio,
                             KqContrastTest.RATIO_TOLERANCE);
                assertTrue(scheme + " tone " + (i + 1), ratio >= tone.get("min").getAsDouble());
            }
            final JsonObject own = side.getAsJsonObject("own");
            assertEquals(scheme, hex(own, "ground"), BubbleTokens.color("kq_ink", dark));
            assertEquals(scheme, hex(own, "ink"), BubbleTokens.color("kq_on_ink", dark));
        }
    }

    @Test
    public void aPlaceholderIsTheTileOfItsKey() throws IOException
    {
        final JsonObject light = side("light");
        for (final String key : PEOPLE)
        {
            final ChatBubbleUiHelper.PlaceholderColors colors =
                    ChatBubbleUiHelper.placeholder_colors(context, key, "Amina", false);
            assertEquals(key, hex(light, "ground"), colors.ground);
            assertEquals(key, toneInk(light, AirModel.Tone.index(key)), colors.ink);
            assertTrue(key, colors.outlined);
            assertEquals(key, hex(light, "outline"), colors.outline);
            // The same person, however their key is written.
            final String lower = key.toLowerCase(Locale.ROOT);
            assertEquals(key, colors.ink, ChatBubbleUiHelper.placeholder_colors(context, lower, "Amina", false).ink);
        }
    }

    @Test
    public void yoursIsOnInkOnInk() throws IOException
    {
        final JsonObject own = side("light").getAsJsonObject("own");
        final ChatBubbleUiHelper.PlaceholderColors colors =
                ChatBubbleUiHelper.placeholder_colors(context, PEOPLE[0], "Amina", true);
        assertEquals(hex(own, "ground"), colors.ground);
        assertEquals(hex(own, "ink"), colors.ink);
        assertFalse(colors.outlined);
    }

    @Test
    public void oneWithoutAKeyTakesTheToneOfTheName() throws IOException
    {
        final JsonObject light = side("light");
        for (final String none : new String[]{null, "", "-1"})
        {
            assertEquals(toneInk(light, AirModel.Tone.index("Straße")),
                         ChatBubbleUiHelper.placeholder_colors(context, none, "Straße", false).ink);
            assertEquals(toneInk(light, AirModel.Tone.index("")),
                         ChatBubbleUiHelper.placeholder_colors(context, none, null, false).ink);
        }
    }

    @Test
    public void theOlderScreensDrawTheirPlaceholdersAsTiles()
    {
        final String helper = code("ChatBubbleUiHelper.java");
        // No black or white by brightness on a colour of the old peer palette any more.
        assertFalse(helper.contains("isColorDarkBrightness"));
        assertFalse(helper.contains("Color.WHITE : Color.BLACK"));
        for (final String drawer : new String[]{
                "static void fill_profile_peer_icon(", "private static void set_peer_placeholder(", DRAWER_ICON})
        {
            final String body = ChatPinsTest.body(helper, drawer);
            assertTrue(drawer, body.contains("placeholder_drawable("));
            assertFalse(drawer, body.contains("peer_name_color("));
        }
        // Your own picture is your own tile: the drawer's own row and the own avatar of the older lists.
        final String drawerOwn = "placeholder_drawable(context, peerPubkey, peerName, size, fontPx, isSelf)";
        assertTrue(bare(ChatPinsTest.body(helper, DRAWER_ICON)).contains(bare(drawerOwn)));
        assertTrue(bare(ChatPinsTest.body(helper, "static void fill_own_avatar_icon("))
                           .contains(bare("16, false, true);")));
    }

    @Test
    public void theOlderScreensDrawTheShapeOfTheTileForPhotoAndPlaceholder()
    {
        final String helper = code("ChatBubbleUiHelper.java");
        final String placeholder = ChatPinsTest.body(helper, "private static Drawable placeholder_drawable(");
        assertTrue(placeholder.contains("buildRoundRect(peer_initials(peerName, peerPubkey), colors.ground, "
                                        + "Math.round(radius))"));
        assertTrue(placeholder.contains("line.setShape(GradientDrawable.RECTANGLE);"));
        assertTrue(placeholder.contains("line.setCornerRadius(radius);"));
        assertFalse(placeholder.contains("GradientDrawable.OVAL"));
        assertFalse(placeholder.contains(".buildRound("));
        // Every picture of those screens is a tile before its placeholder or photo goes in, and no photo is cropped
        // to a circle.
        for (final String fill : new String[]{"static void fill_profile_peer_icon(", DRAWER_ICON})
        {
            final String body = bare(ChatPinsTest.body(helper, fill));
            assertTrue(fill, body.indexOf("as_tile(icon,size);") >= 0
                             && body.indexOf("as_tile(icon,size);") < body.indexOf("placeholder_drawable("));
        }
        final String peer = bare(ChatPinsTest.body(helper, "final boolean resizeLayout, final boolean own)"));
        assertTrue(peer.indexOf("as_tile(avatar,sizePx);") >= 0
                   && peer.indexOf("as_tile(avatar,sizePx);") < peer.indexOf("set_peer_placeholder("));
        assertFalse(helper.contains("circleCrop()"));
    }

    @Test
    public void aTileOfTheOlderScreensIsClippedToTheCornersOfItsSize()
    {
        final float density = context.getResources().getDisplayMetrics().density;
        final int row = Math.round(36 * density);
        final int head = Math.round(120 * density);
        final float control = context.getResources().getDimension(org.khandaq.messenger.R.dimen.kq_radius_control);
        final float sheet = context.getResources().getDimension(org.khandaq.messenger.R.dimen.kq_radius_sheet);
        assertTrue(sheet > control);
        assertEquals("a row's tile", control, ChatBubbleUiHelper.tile_radius(context, row), 0.01f);
        assertEquals("the head of a profile", sheet, ChatBubbleUiHelper.tile_radius(context, head), 0.01f);
        final de.hdodenhof.circleimageview.CircleImageView picture =
                new de.hdodenhof.circleimageview.CircleImageView(context);
        ChatBubbleUiHelper.as_tile(picture, row);
        assertTrue("drawn as an ImageView, not cut to a circle", picture.isDisableCircularTransformation());
        assertTrue(picture.getClipToOutline());
        picture.layout(0, 0, row, row);
        final android.graphics.Outline outline = new android.graphics.Outline();
        picture.getOutlineProvider().getOutline(picture, outline);
        assertEquals(control, outline.getRadius(), 0.01f);
        final android.graphics.Rect bounds = new android.graphics.Rect();
        assertTrue(outline.getRect(bounds));
        assertEquals(new android.graphics.Rect(0, 0, row, row), bounds);
    }

    private static String code(final String name)
    {
        return AntispamOnRequestTest.code(BubbleTokens.read("src/main/java/com/zoffcc/applications/trifa/" + name));
    }

    private static String bare(final String source)
    {
        return source.replaceAll("\\s+", "");
    }
}
