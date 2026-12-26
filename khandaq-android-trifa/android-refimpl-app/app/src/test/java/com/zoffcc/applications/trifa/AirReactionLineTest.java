package com.zoffcc.applications.trifa;

import android.content.Context;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (MSG-46, 26.12.2026; docs/MESSAGE-MENU.md section 3.6): the line of reactions at the bottom of the menu of a
 * group's message. It counts the rows of the list Who reacted, shows three emoji and three faces at most and opens
 * that list; it is a button of the kit's rows, which TalkBack hears with its emoji, its words and its names. The cases
 * are those of tools/message-menu/message_menu_vectors.json, which iOS and the desktop read too.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AirReactionLineTest
{
    private static final String VECTORS = "../../../tools/message-menu/message_menu_vectors.json";
    private static final String OWN = HelperMessageReaction.OWN_MARKER;
    private static final String GROUP = "test-group";
    private static final String A = "A1A1A1" + zeros(58);
    private static final String B = "B2B2B2" + zeros(58);
    private static final String THUMB = "\uD83D\uDC4D";
    private static final String HEART = "\u2764\uFE0F";

    private Context context;

    private static String zeros(final int count)
    {
        final StringBuilder out = new StringBuilder();
        while (out.length() < count)
        {
            out.append('0');
        }
        return out.toString();
    }

    @Before
    public void setUp()
    {
        context = AirReactionFacesTest.appContext();
    }

    private static JsonObject vectors() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        return JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                         .getAsJsonObject();
    }

    private static List<String> strings(final JsonArray array)
    {
        final List<String> out = new ArrayList<>();
        for (final JsonElement one : array)
        {
            out.add(one.getAsString());
        }
        return out;
    }

    @Test
    public void every_reactions_case_lists_and_lines_as_the_reference_says() throws Exception
    {
        final JsonObject vectors = vectors();
        assertFalse(strings(vectors.getAsJsonArray("reactionsPending")).contains("android"));
        int cases = 0;
        for (final JsonElement element : vectors.getAsJsonObject("cases").getAsJsonArray("reactions"))
        {
            final JsonObject vector = element.getAsJsonObject();
            final String name = vector.get("name").getAsString();
            final JsonObject facts = vector.getAsJsonObject("facts");
            final JsonObject expect = vector.getAsJsonObject("expect");
            final JsonArray rows = facts.getAsJsonArray("rows");
            // The reactions the chips show: an album's of all its rows and its caption (MediaAlbumUi.reactionsOf),
            // a message's own.
            final String json;
            if ("album".equals(facts.get("kind").getAsString()))
            {
                final List<String> each = new ArrayList<>();
                for (final JsonElement row : rows)
                {
                    each.add(row.toString());
                }
                json = MediaAlbum.mergedReactions(each);
            }
            else
            {
                assertEquals(name, 1, rows.size());
                json = rows.get(0).toString();
            }
            final boolean group = "group".equals(facts.get("chat").getAsString());
            final boolean privateMessage = facts.has("privateMessage") && facts.get("privateMessage").getAsBoolean();
            final Object line = WhoReactedApi.menuLine(group, privateMessage, json);
            final JsonArray listed = expect.getAsJsonArray("rows");
            if (expect.get("line").isJsonNull())
            {
                assertNull(name, line);
                assertEquals(name, 0, listed.size());
                cases++;
                continue;
            }
            final List<AirReactionWho.Person> people = WhoReactedApi.people(json, facts.get("nowSec").getAsLong(),
                                                                            null);
            assertEquals(name, listed.size(), people.size());
            for (int i = 0; i < people.size(); i++)
            {
                final JsonArray row = listed.get(i).getAsJsonArray();
                assertEquals(name + " row " + i, row.get(0).getAsString(), people.get(i).key);
                assertEquals(name + " row " + i, row.get(1).getAsString(), people.get(i).emoji);
                assertEquals(name + " row " + i, row.get(2).getAsLong(), WhoReactedApi.at(people.get(i)));
            }
            final JsonObject expected = expect.getAsJsonObject("line");
            assertNotNull(name, line);
            assertEquals(name, expected.get("count").getAsInt(), WhoReactedApi.count(line));
            assertEquals(name, people.size(), WhoReactedApi.count(line));
            assertEquals(name, strings(expected.getAsJsonArray("emoji")), WhoReactedApi.emoji(line));
            assertEquals(name, strings(expected.getAsJsonArray("faces")), WhoReactedApi.faces(line));
            cases++;
        }
        assertTrue("reactions cases: " + cases, cases >= 10);
    }

    @Test
    public void the_line_is_a_button_of_the_kit_with_its_emoji_its_count_and_its_faces()
    {
        final Object line = WhoReactedApi.line(
                "[{\"e\":\"" + HEART + "\",\"p\":[\"" + B + "\"]},{\"e\":\"" + THUMB + "\",\"p\":[\"" + A + "\",\""
                + OWN + "\"]}]");
        assertNotNull(line);
        assertEquals(Arrays.asList(OWN, B, A), WhoReactedApi.faces(line));
        final int[] taps = {0};
        final View view = WhoReactedApi.menuRow(context, line, GROUP, v -> taps[0]++);
        final LinearLayout row = (LinearLayout) view;
        assertEquals(LinearLayout.HORIZONTAL, row.getOrientation());
        assertEquals(3, row.getChildCount());
        assertEquals(Math.round(BubbleTokens.dimension("kq_size_menu_row")), row.getMinimumHeight());
        final int icon = Math.round(BubbleTokens.dimension("kq_size_icon"));

        // The emoji where an item has its icon, in the order of the chips.
        final TextView emoji = (TextView) row.getChildAt(0);
        assertEquals(HEART + THUMB, emoji.getText().toString());
        assertEquals(icon, emoji.getMinWidth());
        assertEquals(Math.round(BubbleTokens.dimension("kq_spacing_row_gap")),
                     ((LinearLayout.LayoutParams) emoji.getLayoutParams()).getMarginEnd());
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, emoji.getImportantForAccessibility());

        // The count, as many as the list has rows.
        final TextView words = (TextView) row.getChildAt(1);
        assertEquals("3 reactions", words.getText().toString());
        assertEquals(1f, ((LinearLayout.LayoutParams) words.getLayoutParams()).weight, 0f);
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, words.getImportantForAccessibility());

        // The faces at the end, as large as an icon: you first.
        final AirReactionFaces faces = (AirReactionFaces) row.getChildAt(2);
        assertEquals(3, faces.getChildCount());
        assertEquals(AirTileView.Kind.ME, ((AirTileView) faces.getChildAt(0)).kind());
        assertEquals(AirTileView.Kind.PERSON, ((AirTileView) faces.getChildAt(1)).kind());
        assertEquals(icon, faces.getChildAt(0).getLayoutParams().width);
        faces.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        assertEquals(icon, faces.getMeasuredHeight());

        // One button to TalkBack: the emoji, the words and the names of the faces; a tap opens the list.
        final String you = AirTranscript.spokenName(context.getString(R.string.air_you));
        assertEquals(HEART + " " + THUMB + " 3 reactions, " + you + ", "
                     + AirTranscript.spokenName(AirReactionWho.memberName(GROUP, B)) + ", "
                     + AirTranscript.spokenName(AirReactionWho.memberName(GROUP, A)),
                     row.getContentDescription().toString());
        final AccessibilityNodeInfo node = row.createAccessibilityNodeInfo();
        assertEquals(Button.class.getName(), String.valueOf(node.getClassName()));
        assertTrue(row.isClickable());
        assertTrue(row.isFocusable());
        assertTrue(row.performClick());
        assertEquals(1, taps[0]);
    }

    @Test
    public void one_reaction_is_counted_in_the_singular()
    {
        final Object line = WhoReactedApi.line("[{\"e\":\"" + THUMB + "\",\"p\":[\"" + OWN + "\"]}]");
        assertNotNull(line);
        final LinearLayout row = (LinearLayout) WhoReactedApi.menuRow(context, line, GROUP, v -> {
        });
        assertEquals("1 reaction", ((TextView) row.getChildAt(1)).getText().toString());
        assertEquals(1, ((AirReactionFaces) row.getChildAt(2)).getChildCount());
    }

    @Test
    public void no_line_outside_a_group_nor_without_a_reaction_to_list()
    {
        final String json = "[{\"e\":\"" + THUMB + "\",\"p\":[\"" + A + "\"]}]";
        assertNotNull(WhoReactedApi.menuLine(true, false, json));
        assertNull(WhoReactedApi.menuLine(false, false, json));
        assertNull(WhoReactedApi.menuLine(true, true, json));
        assertNull(WhoReactedApi.menuLine(true, false, null));
        assertNull(WhoReactedApi.menuLine(true, false, "[]"));
        assertNull(WhoReactedApi.menuLine(true, false, "not json"));
        assertNull(WhoReactedApi.menuLine(true, false, "[{\"e\":\"\",\"p\":[],\"t\":{\"" + A + "\":5}}]"));
    }

    @Test
    public void the_words_of_the_line_are_counted_in_the_four_languages()
    {
        final String[][] forms = {
                {"values", "one", "%1$d reaction", "other", "%1$d reactions"},
                {"values-ru", "one", "%1$d реакция", "few", "%1$d реакции", "many", "%1$d реакций", "other",
                 "%1$d реакции"},
                {"values-ar", "zero", "%1$d تفاعل", "one", "%1$d تفاعل", "two", "%1$d تفاعلان", "few",
                 "%1$d تفاعلات", "many", "%1$d تفاعلًا", "other", "%1$d تفاعل"},
                {"values-zh-rCN", "other", "%1$d 个表情回应"}};
        for (final String[] language : forms)
        {
            final String xml = ChatPinsTest.read("src/main/res/" + language[0] + "/strings_air.xml");
            final int at = xml.indexOf("<plurals name=\"air_reactions_count\">");
            assertTrue(language[0], at >= 0);
            final String block = xml.substring(at, xml.indexOf("</plurals>", at));
            for (int i = 1; i < language.length; i += 2)
            {
                assertTrue(language[0] + " " + language[i],
                           block.contains("<item quantity=\"" + language[i] + "\">" + language[i + 1] + "</item>"));
            }
        }
    }
}
