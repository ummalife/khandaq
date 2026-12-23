package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (0.2.56, QA live 2026-11-14): the owner asked for a play icon as in Telegram instead of the word
 * Listen on a voice note, on every platform. The desktop draws it in AirPlayButton; the phone matches it:
 * a 36dp disc with a triangle (11 by 13, 1.5 past the centre, round corners), two round-ended bars (3.5 by 12, 4
 * apart) while the note plays, not mirrored right to left, and the words as what TalkBack says. Redesign v2 (C05
 * voice): the disc is the whole 48dp target, filled in the accent with the glyph in on-accent, and the glyphs keep
 * their 36dp box in its middle; a note that waits has the plate of its bubble and its glyph in meta. Views cannot be
 * built in a JVM test here, so this reads the resources and the sources, as the other audit tests do.
 */
public class AirVoicePlayButtonTest
{
    private static final String DIR = "src/main/";
    private static final String RES = "res/";
    private static final String PLAYER = "java/me/jagar/chatvoiceplayerlibrary/";
    private static final double EPSILON = 1e-9;
    /** The box the glyphs are drawn for, as Size::control on the desktop, in the middle of the disc. */
    private static final double DISC = 36.0;

    @Test
    public void listen_and_pause_are_image_buttons_named_by_their_words()
    {
        final Document layout = xml(RES + "layout/voiceplayerview_main_view.xml");
        final Element play = byId(layout, "@+id/imgPlay");
        final Element pause = byId(layout, "@+id/imgPause");
        for (final Element button : new Element[]{play, pause})
        {
            // An ImageButton is the ImageView both players take the ids for, and TalkBack calls it a button.
            assertEquals("ImageButton", button.getTagName());
            assertEquals("@style/Widget.KQ.Air.VoiceButton", button.getAttribute("style"));
            assertFalse("the words are not drawn", button.hasAttribute("android:text"));
        }
        assertEquals("@string/air_voice_listen", play.getAttribute("android:contentDescription"));
        assertEquals("@drawable/air_voice_ic_play", play.getAttribute("android:src"));
        assertEquals("@string/air_voice_pause", pause.getAttribute("android:contentDescription"));
        assertEquals("@drawable/air_voice_ic_pause", pause.getAttribute("android:src"));
        // At rest the note shows the triangle; the players swap the two while it plays.
        assertFalse(play.hasAttribute("android:visibility"));
        assertEquals("gone", pause.getAttribute("android:visibility"));
    }

    @Test
    public void the_disc_is_the_whole_target_with_the_glyph_box_in_its_middle()
    {
        final Element style = style(xml(RES + "values/air_file_styles.xml"), "Widget.KQ.Air.VoiceButton");
        assertEquals("@dimen/kq_size_voice_play", item(style, "android:layout_width"));
        assertEquals("@dimen/kq_size_voice_play", item(style, "android:layout_height"));
        assertEquals("@drawable/air_voice_bg_play", item(style, "android:background"));
        assertEquals("center", item(style, "android:scaleType"));
        assertEquals("?attr/kqOnAccent", item(style, "android:tint"));

        final double target = dp(item(style, "android:layout_width"));
        assertTrue(target >= 48.0);
        assertEquals(DISC, dp("@dimen/kq_size_control"), EPSILON);
        // The padding leaves the glyph a box of 36 in the middle of the disc, the same on every side, so it stays in
        // the middle in a right-to-left layout too.
        final double padding = dp(item(style, "android:padding"));
        assertEquals(DISC, target - 2 * padding, EPSILON);

        // The disc and the focus ring over it, both the whole target.
        final List<Element> layers = children(xml(RES + "drawable/air_voice_bg_play.xml").getDocumentElement(), "item");
        assertEquals(2, layers.size());
        for (final Element layer : layers)
        {
            assertEquals("@dimen/kq_size_voice_play", layer.getAttribute("android:width"));
            assertEquals("@dimen/kq_size_voice_play", layer.getAttribute("android:height"));
            assertEquals("center", layer.getAttribute("android:gravity"));
        }

        // The wave stands 10 after the disc, as the gap of the desktop, on the first line; the length under them.
        final Document layout = xml(RES + "layout/voiceplayerview_main_view.xml");
        final Element wave = byId(layout, "@+id/containerLinearLayout");
        assertEquals("@dimen/kq_space_10", wave.getAttribute("android:layout_marginStart"));
        assertEquals("@+id/air_voice_top", ((Element) wave.getParentNode()).getAttribute("android:id"));
        assertEquals("@+id/air_voice_meta",
                     ((Element) byId(layout, "@+id/txtTime").getParentNode()).getAttribute("android:id"));
        assertEquals("@+id/air_voice_meta",
                     ((Element) byId(layout, "@+id/txtSpeed").getParentNode()).getAttribute("android:id"));
    }

    @Test
    public void the_disc_is_the_accent_and_a_note_that_waits_the_plate_of_its_bubble()
    {
        final List<Element> layers = children(xml(RES + "drawable/air_voice_bg_play.xml").getDocumentElement(), "item");
        // The disc alone takes the colours of the entry, found by its id.
        assertEquals("@id/air_voice_disc", layers.get(0).getAttribute("android:id"));
        assertEquals("?attr/kqAccent",
                     onlyChild(onlyChild(layers.get(0), "shape"), "solid").getAttribute("android:color"));
        // The focus ring under a keyboard, as on the ink buttons, in its own layer, so it keeps its colour.
        final Element focused = onlyChild(onlyChild(layers.get(1), "selector"), "item");
        assertEquals("true", focused.getAttribute("android:state_focused"));
        final Element ring = onlyChild(onlyChild(focused, "shape"), "stroke");
        assertEquals("?attr/kqFocus", ring.getAttribute("android:color"));
        assertEquals("@dimen/kq_stroke_focus", ring.getAttribute("android:width"));

        // The speed is words on a plate that shows under a finger alone.
        final List<Element> speed = children(xml(RES + "drawable/air_bg_voice_speed.xml").getDocumentElement(), "item");
        assertEquals(2, speed.size());
        assertEquals("@id/air_voice_disc", speed.get(0).getAttribute("android:id"));
        assertEquals("?attr/kqFocus",
                     onlyChild(onlyChild(onlyChild(onlyChild(speed.get(1), "selector"), "item"), "shape"), "stroke")
                             .getAttribute("android:color"));
        for (final Element layer : speed)
        {
            assertEquals("@dimen/kq_space_10", layer.getAttribute("android:top"));
            assertEquals("@dimen/kq_space_10", layer.getAttribute("android:bottom"));
        }

        final String entry = AntispamOnRequestTest.code(read("java/com/zoffcc/applications/trifa/AirFileEntry.java"))
                                                  .replaceAll("\\s+", "");
        // The disc: the plate of the bubble while the note waits, lighter pressed and under a pointer, else the accent;
        // the glyph in meta while it waits, else in on-accent.
        assertTrue(entry.contains("newint[][]{{-android.R.attr.state_enabled},{android.R.attr.state_pressed},"
                                  + "{android.R.attr.state_hovered},{}},newint[]{AirUi.color(context,fill.plate),"
                                  + "pressed,pressed,accent});"));
        assertTrue(entry.contains("newColorStateList(newint[][]{{-android.R.attr.state_enabled},{}},"
                                  + "newint[]{meta,onAccent});"));
        assertTrue(entry.contains("inkVoiceButton(player.findViewById(R.id.imgPlay),discs,glyphs);"));
        assertTrue(entry.contains("inkVoiceButton(player.findViewById(R.id.imgPause),discs,glyphs);"));
        // The wave: what was heard in the accent, the rest in the accent at a third; the length in meta; the speed in
        // the accent.
        assertTrue(entry.contains("((PlayerVisualizerSeekbar)wave).setColors(accent,"
                                  + "ColorUtils.setAlphaComponent(accent,VOICE_REST_ALPHA));"));
        assertTrue(entry.contains("length.setTextColor(meta);"));
        assertTrue(entry.contains("speed.setTextColor(accent);"));

        // A note that waits shows on the plate of each bubble, and a press of the speed on its selected fill, in both
        // themes.
        for (final boolean dark : new boolean[]{false, true})
        {
            for (final String bubble : new String[]{"kq_bubble_own", "kq_bubble_other"})
            {
                assertNotEquals(bubble, BubbleTokens.color(bubble + "_plate", dark),
                                BubbleTokens.color(bubble + "_selected", dark));
                assertNotEquals(bubble, BubbleTokens.color(bubble + "_plate", dark),
                                BubbleTokens.color(bubble + "_meta", dark));
                assertNotEquals(bubble, BubbleTokens.color(bubble, dark), BubbleTokens.color(bubble + "_selected", dark));
            }
        }
    }

    @Test
    public void the_triangle_is_11_by_13_past_the_centre_with_round_corners()
    {
        final Element path = onlyChild(glyph("air_voice_ic_play.xml"), "path");
        final List<List<double[]>> shapes = subpaths(path.getAttribute("android:pathData"));
        assertEquals(1, shapes.size());
        final List<double[]> corners = shapes.get(0);
        assertEquals(3, corners.size());
        assertTrue(path.getAttribute("android:pathData").trim().endsWith("Z"));

        double left = Double.MAX_VALUE, right = -Double.MAX_VALUE, top = Double.MAX_VALUE, bottom = -Double.MAX_VALUE;
        for (final double[] corner : corners)
        {
            left = Math.min(left, corner[0]);
            right = Math.max(right, corner[0]);
            top = Math.min(top, corner[1]);
            bottom = Math.max(bottom, corner[1]);
        }
        assertEquals(11.0, right - left, EPSILON);
        assertEquals(13.0, bottom - top, EPSILON);
        assertEquals(DISC / 2, (top + bottom) / 2, EPSILON);
        // Its weight sits in its left half, so it moves 1.5 past the centre of the disc.
        assertEquals(DISC / 2 + 1.5, (left + right) / 2, EPSILON);
        // It points forward, to the right in either direction: one corner at the far end on the middle line,
        // the other two on the back edge.
        int back = 0;
        for (final double[] corner : corners)
        {
            if (corner[0] == right)
            {
                assertEquals(DISC / 2, corner[1], EPSILON);
            }
            else
            {
                assertEquals(left, corner[0], EPSILON);
                back++;
            }
        }
        assertEquals(2, back);

        // Filled and stroked in the same colour, so the stroke rounds its corners.
        assertEquals("?attr/kqOnInk", path.getAttribute("android:fillColor"));
        assertEquals("?attr/kqOnInk", path.getAttribute("android:strokeColor"));
        assertEquals(2.0, Double.parseDouble(path.getAttribute("android:strokeWidth")), EPSILON);
        assertEquals("round", path.getAttribute("android:strokeLineJoin"));
    }

    @Test
    public void the_bars_are_3_5_by_12_with_round_ends_4_apart()
    {
        final Element path = onlyChild(glyph("air_voice_ic_pause.xml"), "path");
        final double width = Double.parseDouble(path.getAttribute("android:strokeWidth"));
        assertEquals(3.5, width, EPSILON);
        // Each bar is a vertical line stroked with round caps: a round end of half its width at both ends.
        assertEquals("round", path.getAttribute("android:strokeLineCap"));
        assertEquals("#00000000", path.getAttribute("android:fillColor"));
        assertEquals("?attr/kqOnInk", path.getAttribute("android:strokeColor"));

        final List<List<double[]>> bars = subpaths(path.getAttribute("android:pathData"));
        assertEquals(2, bars.size());
        final double[] middles = new double[2];
        for (int i = 0; i < 2; i++)
        {
            final List<double[]> bar = bars.get(i);
            assertEquals(2, bar.size());
            assertEquals("a bar stands upright", bar.get(0)[0], bar.get(1)[0], EPSILON);
            final double top = Math.min(bar.get(0)[1], bar.get(1)[1]) - width / 2;
            final double bottom = Math.max(bar.get(0)[1], bar.get(1)[1]) + width / 2;
            assertEquals(12.0, bottom - top, EPSILON);
            assertEquals(DISC / 2, (top + bottom) / 2, EPSILON);
            middles[i] = bar.get(0)[0];
        }
        final double gap = (Math.max(middles[0], middles[1]) - width / 2) - (Math.min(middles[0], middles[1]) + width / 2);
        assertEquals(4.0, gap, EPSILON);
        assertEquals(DISC / 2, (middles[0] + middles[1]) / 2, EPSILON);
    }

    @Test
    public void both_players_keep_the_ids_the_swap_and_the_long_press()
    {
        for (final String player : new String[]{"VoicePlayerView.java", "vVoicePlayerView.java"})
        {
            final String source = read(PLAYER + player);
            assertTrue(player, source.contains("inflate(R.layout.voiceplayerview_main_view, this);"));
            // The ids are ImageButtons: a TextView field would fail at run time with a ClassCastException.
            assertTrue(player, source.contains("private ImageView imgPlay, imgPause;"));
            assertFalse(player, source.contains("TextView imgPlay"));
            assertFalse(player, source.contains("TextView imgPause"));
            assertTrue(player, source.contains("imgPlay = this.findViewById(R.id.imgPlay);"));
            assertTrue(player, source.contains("imgPause = this.findViewById(R.id.imgPause);"));
            assertTrue(player, source.contains("imgPlay.setOnClickListener(imgPlayClickListener);"));
            assertTrue(player, source.contains("imgPause.setOnClickListener(imgPauseClickListener);"));
            // The swap, Pause while the note plays and Listen else, hands the focus over (accessibility A-11,
            // AirFocusKeep.handOver; VoiceFocusTest).
            assertTrue(player, source.contains("AirFocusKeep.handOver(imgPlay, imgPause);"));
            assertTrue(player, source.contains("AirFocusKeep.handOver(imgPause, imgPlay);"));
            // A long press on the button still selects the note (#192): the player takes the gesture over.
            assertTrue(player, source.contains("return true; // steal the rest of the gesture from the play button / seekbar"));
            assertTrue(player, source.contains("t.performLongClick();"));
        }
    }

    @Test
    public void the_words_stay_in_the_four_languages_for_talkback()
    {
        for (final String values : new String[]{"values", "values-ru", "values-ar", "values-zh-rCN"})
        {
            final Document strings = xml(RES + values + "/strings_air_files.xml");
            for (final String name : new String[]{"air_voice_listen", "air_voice_pause"})
            {
                assertFalse(values + "/" + name, named(strings, "string", name).getTextContent().trim().isEmpty());
            }
        }
    }

    // ---- helpers ----

    /** A glyph is drawn for the 36dp disc, scales with it, and keeps its direction right to left. */
    private static Element glyph(final String name)
    {
        final Element vector = xml(RES + "drawable/" + name).getDocumentElement();
        assertEquals("vector", vector.getTagName());
        assertEquals("@dimen/kq_size_control", vector.getAttribute("android:width"));
        assertEquals("@dimen/kq_size_control", vector.getAttribute("android:height"));
        assertEquals(DISC, Double.parseDouble(vector.getAttribute("android:viewportWidth")), EPSILON);
        assertEquals(DISC, Double.parseDouble(vector.getAttribute("android:viewportHeight")), EPSILON);
        assertEquals("false", vector.getAttribute("android:autoMirrored"));
        return vector;
    }

    /** The subpaths of a path written in absolute M, L, H, V and Z, as their points. */
    private static List<List<double[]>> subpaths(final String data)
    {
        assertTrue("absolute M, L, H, V and Z only: " + data, data.matches("[MLHVZ0-9.,\\s-]+"));
        final List<List<double[]>> out = new ArrayList<>();
        final Matcher command = Pattern.compile("([MLHVZ])([^MLHVZ]*)").matcher(data);
        List<double[]> current = null;
        double[] at = null;
        while (command.find())
        {
            final String args = command.group(2).trim();
            final String[] parts = args.isEmpty() ? new String[0] : args.split("[,\\s]+");
            final double[] n = new double[parts.length];
            for (int i = 0; i < parts.length; i++)
            {
                n[i] = Double.parseDouble(parts[i]);
            }
            switch (command.group(1))
            {
                case "M":
                    assertEquals(data, 2, n.length);
                    current = new ArrayList<>();
                    out.add(current);
                    at = new double[]{n[0], n[1]};
                    break;
                case "L":
                    assertEquals(data, 2, n.length);
                    at = new double[]{n[0], n[1]};
                    break;
                case "H":
                    assertEquals(data, 1, n.length);
                    at = new double[]{n[0], at[1]};
                    break;
                case "V":
                    assertEquals(data, 1, n.length);
                    at = new double[]{at[0], n[0]};
                    break;
                default:
                    assertEquals(data, 0, n.length);
                    continue;
            }
            if (current == null)
            {
                fail("a path starts with M: " + data);
            }
            current.add(at);
        }
        return out;
    }

    /** A dimension in dp: a literal one or a kq_dimens token. */
    private static double dp(final String value)
    {
        String literal = value;
        if (value.startsWith("@dimen/"))
        {
            literal = named(xml(RES + "values/kq_dimens.xml"), "dimen", value.substring("@dimen/".length()))
                    .getTextContent().trim();
        }
        assertTrue(value + " = " + literal, literal.endsWith("dp"));
        return Double.parseDouble(literal.substring(0, literal.length() - 2));
    }

    private static Element style(final Document styles, final String name)
    {
        return named(styles, "style", name);
    }

    private static String item(final Element style, final String name)
    {
        return named(style, "item", name).getTextContent().trim();
    }

    private static Element named(final Node parent, final String tag, final String name)
    {
        final NodeList nodes = parent instanceof Document ? ((Document) parent).getElementsByTagName(tag)
                                                          : ((Element) parent).getElementsByTagName(tag);
        Element found = null;
        for (int i = 0; i < nodes.getLength(); i++)
        {
            final Element element = (Element) nodes.item(i);
            if (name.equals(element.getAttribute("name")))
            {
                assertTrue("one " + tag + " " + name, found == null);
                found = element;
            }
        }
        if (found == null)
        {
            fail("no " + tag + " " + name);
        }
        return found;
    }

    private static Element byId(final Document layout, final String id)
    {
        final NodeList nodes = layout.getElementsByTagName("*");
        Element found = null;
        for (int i = 0; i < nodes.getLength(); i++)
        {
            final Element element = (Element) nodes.item(i);
            if (id.equals(element.getAttribute("android:id")))
            {
                assertTrue("one view " + id, found == null);
                found = element;
            }
        }
        if (found == null)
        {
            fail("no view " + id);
        }
        return found;
    }

    private static List<Element> children(final Element parent, final String tag)
    {
        final List<Element> out = new ArrayList<>();
        for (Node child = parent.getFirstChild(); child != null; child = child.getNextSibling())
        {
            if (child instanceof Element && tag.equals(((Element) child).getTagName()))
            {
                out.add((Element) child);
            }
        }
        return out;
    }

    private static Element onlyChild(final Element parent, final String tag)
    {
        final List<Element> found = children(parent, tag);
        assertEquals("one " + tag + " in " + parent.getTagName(), 1, found.size());
        return found.get(0);
    }

    private static Document xml(final String name)
    {
        try
        {
            return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file(name));
        }
        catch (Exception e)
        {
            throw new AssertionError("cannot read " + name, e);
        }
    }

    private static String read(final String name)
    {
        try
        {
            return new String(Files.readAllBytes(file(name).toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
        catch (IOException e)
        {
            throw new AssertionError("cannot read " + name, e);
        }
    }

    private static File file(final String name)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + DIR + name);
            if (f.isFile())
            {
                return f;
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
