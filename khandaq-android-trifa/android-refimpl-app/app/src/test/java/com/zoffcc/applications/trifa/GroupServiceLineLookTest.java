package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.khandaq.messenger.R;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import java.util.TimeZone;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (owner, 30.11.2026): the look of a service line of a group: since the bubbles (01.12.2026, #102) words in the
 * middle in the caption type and the second ink on the service plate, at most two lines, without the meta, 2 from a
 * service line beside it and 8 from any other row; the names on it in the members' tones, readable (WCAG AA) on the
 * plate and on every ground of the conversation in both themes.
 * The views are Android's, so the wiring is read from the sources (comments left out), as the other audit tests do.
 */
public class GroupServiceLineLookTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";

    @Test
    public void a_service_line_is_a_short_quiet_line_in_the_middle()
    {
        final String transcript = code("AirTranscript.java");
        final String group = bare(body(transcript, "static void bindGroupText("));
        // The caption type at the size the user picked, set before its words are; the second ink of its plate.
        assertTrue(group.contains(bare("final boolean line = entry.system;")));
        assertTrue(group.contains(bare("if (line) { look(views, m.id, AirBubbleRow.Side.CENTER, AirBubbleLayout.Kind.LINE,"
                                       + " AirBubbleFill.SERVICE); }")));
        final String before = bare(body(transcript, "static void beforeGroupText("));
        assertTrue(before.contains(bare("if (line) { textSize(text, R.dimen.kq_text_caption, R.dimen.kq_line_caption); }")));
        assertTrue(before.contains(bare("inkWords(text, line ? AirBubbleFill.SERVICE : fillOf(m, mentionsYou));")));
        assertEquals(R.color.kq_ink_2, AirBubbleFill.SERVICE.ink);
        assertEquals(R.color.kq_service_plate, AirBubbleFill.SERVICE.fill);
        // Its look after its time is set and before TalkBack's sentence is made, which still says the time.
        assertTrue(group.indexOf("bindTime(") < group.indexOf(bare("serviceLine(views, line);")));
        assertTrue(group.indexOf(bare("serviceLine(views, line);")) < group.indexOf("bindGroupState("));
        assertTrue(bare(body(transcript, "private static void bindGroupState(")).contains(
                bare("spoken(context, (entry.authorSpoken != null) ? entry.authorSpoken : entry.author,"
                     + " views.time.getText(),")));

        final String line = bare(body(transcript, "private static void serviceLine("));
        assertTrue(line.contains(bare("views.text.setTextAlignment(line ? View.TEXT_ALIGNMENT_CENTER"
                                      + " : View.TEXT_ALIGNMENT_TEXT_START);")));
        assertTrue(line.contains(bare("views.text.setMaxLines(line ? SERVICE_LINE_MAX_LINES : Integer.MAX_VALUE);")));
        assertTrue(line.contains(bare("views.text.setEllipsize(line ? TextUtils.TruncateAt.END : null);")));
        assertTrue(line.contains(bare("if (line) { views.time.setVisibility(View.GONE); if (views.edited != null) {"
                                      + " views.edited.setVisibility(View.GONE); } }")));
        assertEquals(2, AirTranscript.SERVICE_LINE_MAX_LINES);
        // The text of every other entry starts where its paragraph does, as the layout has it.
        assertTrue(read(RES + "layout/air_entry_text.xml").contains("android:textAlignment=\"textStart\""));
    }

    @Test
    public void service_lines_in_a_row_stand_close_and_apart_from_other_entries()
    {
        final TimeZone zone = TimeZone.getTimeZone("UTC");
        final long noon = 1764590400000L;
        final AirConversationModel.RunKey line = AirConversationModel.RunKey.line(noon);
        final AirConversationModel.RunKey nextLine = AirConversationModel.RunKey.line(noon + 60_000L);
        final AirConversationModel.RunKey entry = new AirConversationModel.RunKey("A", noon + 120_000L, true);
        // Redesign v2 (16.12.2026): 4 within, 10 between (they were 2 and 8).
        final AirBubbleRun.Sizes sizes = new AirBubbleRun.Sizes(16, 6, 4, 4, 10);
        // Two lines beside each other, each on its own plate, round at every corner.
        final AirBubbleRun.Answer second = AirBubbleRun.of(line, false, nextLine, false, null, false, zone, sizes);
        assertEquals(4, second.gapAbove);
        assertEquals(16, second.bottomStart);
        assertEquals(16, second.bottomEnd);
        // A line after a message, a message after a line, and a line whose unread mark or day stands between.
        assertEquals(10, AirBubbleRun.of(entry, false, nextLine, false, null, false, zone, sizes).gapAbove);
        assertEquals(10, AirBubbleRun.of(nextLine, false, entry, false, null, false, zone, sizes).gapAbove);
        assertEquals(10, AirBubbleRun.of(line, true, nextLine, false, null, false, zone, sizes).gapAbove);
        assertEquals(10, AirBubbleRun.of(line, false, AirConversationModel.RunKey.line(noon + 86_400_000L), false, null,
                                         false, zone, sizes).gapAbove);

        // The neighbour the list shows, past the rows it hides.
        final String rows = bare(code("AirBubbles.java"));
        assertTrue(rows.contains(bare("GroupMessageLayoutHelper.isRenderableMessage(")));
        assertEquals("4dp", dimen("values/kq_dimens.xml", "kq_spacing_related"));
        assertEquals("10dp", dimen("values/kq_dimens.xml", "kq_spacing_between"));
        // The caption of Android since the redesign v2 (16.12.2026): the kit's 13sp at 1.38 (12.5/16 before).
        assertEquals("13sp", dimen("values/kq_dimens.xml", "kq_text_caption"));
        assertEquals("17.94sp", dimen("values/kq_dimens.xml", "kq_line_caption"));
        // No padding of its own holds a row apart any more.
        assertFalse(read(RES + "layout/air_entry_text.xml").contains("air_entry_inset"));
    }

    @Test
    public void the_line_and_its_names_are_readable_on_every_ground_in_both_themes()
    {
        for (final String folder : new String[]{"values", "values-night"})
        {
            final Map<String, String> colors = colors(folder);
            for (final String ground : new String[]{"kq_service_plate", "kq_bg", "kq_surface", "kq_selected"})
            {
                final String back = colors.get(ground);
                assertRatio(folder + " kq_ink_2 on " + ground, colors.get("kq_ink_2"), back);
                for (int tone = 1; tone <= 6; tone++)
                {
                    assertRatio(folder + " kq_tone_" + tone + " on " + ground, colors.get("kq_tone_" + tone), back);
                }
            }
        }
        // The tones of the names are the tones AirUi gives a member (the author's over an entry).
        final String ui = bare(code("AirUi.java"));
        for (int tone = 1; tone <= 6; tone++)
        {
            assertTrue(ui.contains("R.color.kq_tone_" + tone));
        }
        assertTrue(bare(code("AirSystemLine.java")).contains(bare("return AirUi.toneColor(context, AirModel.Tone.index(key));")));
    }

    // ---- helpers ----

    private static void assertRatio(final String what, final String ink, final String ground)
    {
        final double ratio = contrast(ink, ground);
        assertTrue(what + ": " + ratio, ratio >= 4.5);
    }

    private static double contrast(final String a, final String b)
    {
        final double la = luminance(a);
        final double lb = luminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    private static double luminance(final String hex)
    {
        final String rgb = hex.substring(hex.length() - 6);
        double sum = 0;
        final double[] weights = {0.2126, 0.7152, 0.0722};
        for (int i = 0; i < 3; i++)
        {
            final double c = Integer.parseInt(rgb.substring(2 * i, 2 * i + 2), 16) / 255.0;
            sum += weights[i] * (c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4));
        }
        return sum;
    }

    private static Map<String, String> colors(final String folder)
    {
        final Map<String, String> out = new HashMap<>();
        try
        {
            final NodeList nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                                                         .parse(file(RES + folder + "/kq_colors.xml"))
                                                         .getElementsByTagName("color");
            for (int i = 0; i < nodes.getLength(); i++)
            {
                final Element element = (Element) nodes.item(i);
                out.put(element.getAttribute("name"), element.getTextContent().trim());
            }
        }
        catch (Exception e)
        {
            throw new AssertionError(folder, e);
        }
        return out;
    }

    private static String dimen(final String file, final String name)
    {
        final String xml = read(RES + file);
        final String open = "<dimen name=\"" + name + "\">";
        final int at = xml.indexOf(open);
        assertTrue(file + " " + name, at >= 0);
        return xml.substring(at + open.length(), xml.indexOf("</dimen>", at)).trim();
    }

    private static String code(final String name)
    {
        return AntispamOnRequestTest.code(read(JAVA + name));
    }

    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (c == '{')
            {
                depth++;
            }
            else if (c == '}')
            {
                depth--;
                if (depth == 0)
                {
                    return text.substring(open + 1, i);
                }
            }
        }
        throw new AssertionError(head + " has no end");
    }

    private static String bare(final String source)
    {
        return source.replaceAll("\\s+", "");
    }

    private static File file(final String name)
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + name);
            if (f.isFile())
            {
                return f;
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }

    private static String read(final String name)
    {
        try
        {
            return new String(Files.readAllBytes(file(name).toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
        catch (IOException e)
        {
            throw new AssertionError(name, e);
        }
    }
}
