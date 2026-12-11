package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (X-1, CNT-12, 12.12.2026): the menu of a row of the chat list against the `row` cases of
 * tools/message-menu/message_menu_vectors.json (docs/MESSAGE-MENU.md section 5), the facts of each case mapped to
 * AirRowMenu's; ChatRowMenuOrderTest checks that the rows' XML menus stand the items in the same order.
 */
public class AirRowMenuTest
{
    static final String VECTORS = "../../../tools/message-menu/message_menu_vectors.json";

    @Test
    public void every_row_case_has_its_items_in_their_order()
    {
        int cases = 0;
        for (final JsonElement e : rowCases())
        {
            final JsonObject c = e.getAsJsonObject();
            assertEquals(c.get("name").getAsString(), names(c.getAsJsonArray("expect")),
                         vectorNames(AirRowMenu.items(facts(c.getAsJsonObject("facts")))));
            cases++;
        }
        assertEquals(11, cases);
    }

    @Test
    public void the_items_are_the_vectors_items_in_the_vectors_order()
    {
        final List<String> order = names(vectors().getAsJsonArray("rowItems"));
        final List<String> ours = new ArrayList<>();
        for (final AirRowMenu.Item item : AirRowMenu.Item.values())
        {
            ours.add(vectorName(item));
        }
        assertEquals(order, ours);
    }

    @Test
    public void what_cannot_be_taken_back_is_leave_delete_and_remove_contact()
    {
        final List<AirRowMenu.Item> destructive = new ArrayList<>();
        for (final AirRowMenu.Item item : AirRowMenu.Item.values())
        {
            if (item.destructive())
            {
                destructive.add(item);
            }
        }
        assertEquals(Arrays.asList(AirRowMenu.Item.LEAVE_GROUP, AirRowMenu.Item.DELETE,
                                   AirRowMenu.Item.REMOVE_CONTACT), destructive);
    }

    @Test
    public void select_is_left_out_where_the_list_cannot_choose()
    {
        final AirRowMenu.Facts person = AirRowMenu.Facts.person(false, false);
        assertTrue(AirRowActions.items(person, true).contains(AirRowMenu.Item.SELECT));
        assertTrue(!AirRowActions.items(person, false).contains(AirRowMenu.Item.SELECT));
        final List<AirRowMenu.Item> without = new ArrayList<>(AirRowMenu.items(person));
        without.remove(AirRowMenu.Item.SELECT);
        assertEquals(without, AirRowActions.items(person, false));
    }

    // ---- the vectors ----

    static AirRowMenu.Facts facts(final JsonObject f)
    {
        final String kind = f.get("kind").getAsString();
        final boolean pinned = flag(f, "pinned", false);
        final boolean favorite = flag(f, "favorite", false);
        switch (kind)
        {
            case "person":
                return AirRowMenu.Facts.person(pinned, favorite);
            case "contact":
                return AirRowMenu.Facts.contact();
            case "saved":
                return AirRowMenu.Facts.saved(pinned);
            case "group":
            case "community":
                return AirRowMenu.Facts.group("community".equals(kind), pinned, favorite, flag(f, "joined", true),
                                              flag(f, "renames", false), flag(f, "sharesKey", false));
            default:
                throw new AssertionError("a kind of row this client does not know: " + kind);
        }
    }

    /** An item by the vectors' name: PIN pin, INVITE_TO_GROUP inviteToGroup. */
    static String vectorName(final AirRowMenu.Item item)
    {
        final String[] words = item.name().toLowerCase(Locale.ROOT).split("_");
        final StringBuilder name = new StringBuilder(words[0]);
        for (int i = 1; i < words.length; i++)
        {
            name.append(Character.toUpperCase(words[i].charAt(0))).append(words[i].substring(1));
        }
        return name.toString();
    }

    static List<String> vectorNames(final List<AirRowMenu.Item> items)
    {
        final List<String> out = new ArrayList<>();
        for (final AirRowMenu.Item item : items)
        {
            out.add(vectorName(item));
        }
        return out;
    }

    static List<String> names(final com.google.gson.JsonArray array)
    {
        final List<String> out = new ArrayList<>();
        for (final JsonElement item : array)
        {
            out.add(item.getAsString());
        }
        return out;
    }

    private static boolean flag(final JsonObject f, final String name, final boolean fallback)
    {
        return f.has(name) ? f.get(name).getAsBoolean() : fallback;
    }

    static com.google.gson.JsonArray rowCases()
    {
        return vectors().getAsJsonObject("cases").getAsJsonArray("row");
    }

    static JsonObject vectors()
    {
        try
        {
            File file = new File(VECTORS);
            if (!file.isFile())
            {
                file = new File("../" + VECTORS);
            }
            assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
            return JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                             .getAsJsonObject();
        }
        catch (Exception e)
        {
            throw new AssertionError(e);
        }
    }
}
