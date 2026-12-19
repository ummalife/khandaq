package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.SimpleTimeZone;
import java.util.TimeZone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, MED-29): ChatGallery against every vector of tools/chat-gallery/chat_gallery_vectors.json
 * (docs/CHAT-GALLERY.md section 9), read from the repository, never from a copy: the tab of a file, what the gallery
 * shows under auto-delete and hidden members, its order and its days in several zones, and an item not here.
 */
public class ChatGalleryVectorsTest
{
    private static final String VECTORS = "../../../tools/chat-gallery/chat_gallery_vectors.json";

    private static JsonObject vectors;

    @BeforeClass
    public static void read() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        vectors = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                            .getAsJsonObject();
    }

    @Test
    public void the_contract_and_its_tabs()
    {
        assertEquals("docs/CHAT-GALLERY.md", vectors.get("contract").getAsString());
        assertEquals(1, vectors.get("version").getAsInt());
        final JsonArray tabs = vectors.getAsJsonArray("tabs");
        assertEquals(ChatGallery.Tab.values().length, tabs.size());
        for (int i = 0; i < tabs.size(); i++)
        {
            assertEquals(tabs.get(i).getAsString(), name(ChatGallery.Tab.values()[i]));
        }
        // Android follows every part: nothing of it is pending.
        assertFalse(vectors.getAsJsonObject("pending").has("android"));
    }

    @Test
    public void every_file_has_its_tab_and_its_kind()
    {
        final JsonArray all = vectors.getAsJsonArray("tab");
        assertFalse(all.size() == 0);
        for (final JsonElement e : all)
        {
            final JsonObject v = e.getAsJsonObject();
            final ChatGallery.Kind kind = ChatGallery.kindOfName(v.get("file").getAsString(), v.get("size").getAsLong(),
                                                                 v.get("fileId").getAsString(), true);
            final JsonObject expect = v.getAsJsonObject("expect");
            assertEquals(v.get("name").getAsString(), expect.get("kind").getAsString(), name(kind));
            assertEquals(v.get("name").getAsString(), expect.get("tab").getAsString(), name(kind.tab));
        }
    }

    @Test
    public void the_gallery_shows_what_the_log_shows()
    {
        final JsonArray all = vectors.getAsJsonArray("shown");
        assertFalse(all.size() == 0);
        for (final JsonElement e : all)
        {
            final JsonObject v = e.getAsJsonObject();
            final long now = v.get("nowMs").getAsLong();
            final ChatGallery.Shown shown = new ChatGallery.Shown();
            final List<Long> ids = new ArrayList<>();
            for (final JsonElement r : v.getAsJsonArray("rows"))
            {
                final JsonObject row = r.getAsJsonObject();
                final long end = row.get("endMs").isJsonNull() ? 0L : row.get("endMs").getAsLong();
                if (shown.shows(end, flag(row, "hiddenMember"), flag(row, "tray"), now))
                {
                    ids.add(row.get("id").getAsLong());
                }
            }
            final JsonObject expect = v.getAsJsonObject("expect");
            final String name = v.get("name").getAsString();
            assertEquals(name, longs(expect.getAsJsonArray("shown")), ids);
            final long next = expect.get("nextEndMs").isJsonNull() ? 0L : expect.get("nextEndMs").getAsLong();
            assertEquals(name, next, shown.nextEndMs());
        }
    }

    @Test
    public void the_items_stand_newest_first_under_their_days()
    {
        final JsonArray all = vectors.getAsJsonArray("order");
        assertFalse(all.size() == 0);
        for (final JsonElement e : all)
        {
            final JsonObject v = e.getAsJsonObject();
            final TimeZone zone = new SimpleTimeZone(v.get("zone").getAsInt() * 60_000, "vector");
            final List<ChatGallery.Placed<Long>> items = new ArrayList<>();
            for (final JsonElement i : v.getAsJsonArray("items"))
            {
                final JsonObject item = i.getAsJsonObject();
                final JsonElement album = item.get("album");
                final boolean alone = album.isJsonNull();
                items.add(new ChatGallery.Placed<>(item.get("id").getAsLong(), item.get("timeMs").getAsLong(),
                                                   alone ? null : album.getAsJsonObject().get("key").getAsString(),
                                                   alone ? 0 : album.getAsJsonObject().get("index").getAsInt()));
            }
            final List<ChatGallery.Section<Long>> sections =
                    ChatGallery.sections(items, v.get("nowMs").getAsLong(), zone);
            final String name = v.get("name").getAsString();
            final JsonArray expect = v.getAsJsonObject("expect").getAsJsonArray("sections");
            assertEquals(name, expect.size(), sections.size());
            for (int s = 0; s < expect.size(); s++)
            {
                final JsonObject want = expect.get(s).getAsJsonObject();
                final ChatGallery.Section<Long> got = sections.get(s);
                assertEquals(name, want.get("day").getAsString(), String.format(Locale.ROOT, "%04d-%02d-%02d",
                        got.day / 10000, (got.day / 100) % 100, got.day % 100));
                assertEquals(name, want.get("mark").getAsString(), mark(got.mark));
                assertEquals(name, longs(want.getAsJsonArray("items")), got.items);
            }
        }
    }

    /**
     * Sections 5 and 6: an item's state, its mark and its tap; and, since version 2 of the contract (19.12.2026), what a
     * tap on an item not here does where it stands (inPlace, ChatGallery.inPlace), null for one that is here.
     */
    @Test
    public void an_item_not_here_shows_its_mark_and_goes_to_its_message()
    {
        final JsonArray all = vectors.getAsJsonArray("state");
        assertFalse(all.size() == 0);
        for (final JsonElement e : all)
        {
            final JsonObject v = e.getAsJsonObject();
            final ChatGallery.Kind kind = ChatGallery.Kind.valueOf(v.get("kind").getAsString().toUpperCase(Locale.ROOT));
            final ChatGallery.State state = ChatGallery.stateOf(v.get("ours").getAsBoolean(),
                                                                transfer(v.get("transfer").getAsString()),
                                                                flag(v, "unshown"));
            final JsonObject expect = v.getAsJsonObject("expect");
            final String name = v.get("name").getAsString();
            assertEquals(name, expect.get("state").getAsString(), name(state));
            final String mark = (state == ChatGallery.State.HERE) ? null : name(state);
            assertEquals(name, expect.get("mark").isJsonNull() ? null : expect.get("mark").getAsString(), mark);
            assertEquals(name, expect.get("tap").getAsString(), name(ChatGallery.tapOf(kind, state)));
            assertTrue(name, expect.has("inPlace"));
            final ChatGallery.InPlace inPlace = ChatGallery.inPlace(state);
            assertEquals(name, expect.get("inPlace").isJsonNull() ? null : expect.get("inPlace").getAsString(),
                         (inPlace == null) ? null : inPlace.name().toLowerCase(Locale.ROOT));
        }
    }

    private static ChatGallery.Transfer transfer(final String vector)
    {
        switch (vector)
        {
            case "done":
                return ChatGallery.Transfer.DONE;
            case "offered":
                return ChatGallery.Transfer.OFFERED;
            case "moving":
                return ChatGallery.Transfer.MOVING;
            case "waitsConnection":
                return ChatGallery.Transfer.WAITS_CONNECTION;
            case "stopped":
                return ChatGallery.Transfer.STOPPED;
            case "declined":
                return ChatGallery.Transfer.DECLINED;
            case "preparing":
                return ChatGallery.Transfer.PREPARING;
            default:
                throw new AssertionError("a transfer the vectors do not name: " + vector);
        }
    }

    private static String mark(final AirConversationModel.DayKind kind)
    {
        switch (kind)
        {
            case TODAY:
                return "today";
            case YESTERDAY:
                return "yesterday";
            case SAME_YEAR:
                return "sameYear";
            case OTHER_YEAR:
            default:
                return "otherYear";
        }
    }

    private static String name(final Enum<?> value)
    {
        return value.name().toLowerCase(Locale.ROOT);
    }

    private static boolean flag(final JsonObject o, final String key)
    {
        return o.has(key) && o.get(key).getAsBoolean();
    }

    private static List<Long> longs(final JsonArray array)
    {
        final List<Long> out = new ArrayList<>();
        for (final JsonElement e : array)
        {
            out.add(e.getAsLong());
        }
        return out;
    }
}
