package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (X-1, 10.12.2026): the menu of a message and the line under it (AirMessageMenu) against every case of
 * tools/message-menu/message_menu_vectors.json (docs/MESSAGE-MENU.md sections 2 and 3), read from the repository.
 * The facts of a case are mapped to what AirMessagePopup tells the menu; Report is offered where HelperMessageReport
 * offers it (someone else's message in a group), Pin where a message has a row to pin.
 */
public class MessageMenuVectorsTest
{
    private static final String VECTORS = "../../../tools/message-menu/message_menu_vectors.json";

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
    public void every_menu_case_gives_its_items_in_their_order()
    {
        int cases = 0;
        for (final JsonElement e : vectors.getAsJsonObject("cases").getAsJsonArray("menu"))
        {
            final JsonObject c = e.getAsJsonObject();
            final JsonObject facts = c.getAsJsonObject("facts");
            final List<String> expected = new ArrayList<>();
            for (final JsonElement item : c.getAsJsonObject("expect").getAsJsonArray("items"))
            {
                expected.add(item.getAsString());
            }
            final List<String> got = new ArrayList<>();
            for (final AirMessageMenu.Item item : AirMessageMenu.items(menuFacts(facts)))
            {
                got.add(key(item));
            }
            assertEquals(c.get("name").getAsString(), expected, got);
            cases++;
        }
        assertTrue("menu cases: " + cases, cases >= 30);
    }

    @Test
    public void every_footer_case_gives_its_line()
    {
        int cases = 0;
        for (final JsonElement e : vectors.getAsJsonObject("cases").getAsJsonArray("footer"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String name = c.get("name").getAsString();
            final JsonObject f = c.getAsJsonObject("facts");
            final JsonObject expect = c.getAsJsonObject("expect");
            final String chat = f.get("chat").getAsString();
            final boolean ours = bool(f, "ours", false);
            final AirMessageMenu.Footer footer = AirMessageMenu.footer(ours, "group".equals(chat), "saved".equals(chat),
                                                                       status(f.get("mark").getAsString()),
                                                                       number(f, "readAtMs"),
                                                                       number(f, "deliveredAtMs"));
            final TimeZone zone = TimeZone.getTimeZone(
                    String.format(Locale.ROOT, "GMT%+03d:%02d", f.get("zone").getAsInt() / 60,
                                  Math.abs(f.get("zone").getAsInt() % 60)));
            final long now = f.get("nowMs").getAsLong();
            assertEquals(name, expect.get("state").getAsString(), state(footer.kind));
            assertEquals(name, text(expect, "words"), wordsKey(AirMessageMenu.wordsOf(footer, now, zone)));
            assertEquals(name, text(expect, "day"),
                         (footer.atMs > 0L) ? dayKey(AirMessageMenu.dayOf(footer.atMs, now, zone)) : null);
            assertEquals(name, text(expect, "local"), (footer.atMs > 0L) ? local(footer.atMs, zone) : null);
            // The mark the line starts with is the one the log draws (AirTranscript.setMarkIcon with the same status).
            cases++;
        }
        assertTrue("footer cases: " + cases, cases >= 23);
    }

    @Test
    public void the_words_of_the_line_are_androids_english_strings()
    {
        final JsonObject words = vectors.getAsJsonObject("footerWords");
        final String strings = ChatPinsTest.read("src/main/res/values/strings_air.xml");
        final String[][] keys = {{"sending", "air_delivery_sending"}, {"sent", "air_delivery_sent"},
                                 {"deliveredToday", "air_msg_delivered_today"},
                                 {"deliveredYesterday", "air_msg_delivered_yesterday"},
                                 {"deliveredOn", "air_msg_delivered_on"}, {"delivered", "air_delivery_delivered"},
                                 {"readToday", "air_msg_read_today"}, {"readYesterday", "air_msg_read_yesterday"},
                                 {"readOn", "air_msg_read_on"}, {"read", "air_msg_read"}};
        for (final String[] key : keys)
        {
            final String english = words.get(key[0]).getAsString().replace("%1", "%1$s").replace("%2", "%2$s");
            assertTrue(key[0], strings.contains("<string name=\"" + key[1] + "\">" + english + "</string>"));
        }
    }

    // ---- the mapping ----

    /** What AirMessagePopup tells AirMessageMenu of the message of a case. */
    static AirMessageMenu.Facts menuFacts(final JsonObject f)
    {
        final String chat = f.get("chat").getAsString();
        final String kind = f.get("kind").getAsString();
        final AirMessageMenu.Facts facts = new AirMessageMenu.Facts();
        // Every message of Saved Messages is ours (the popup: direction 1).
        facts.own = "saved".equals(chat) || bool(f, "ours", false);
        facts.group = "group".equals(chat);
        // The popup: FavoritesChatHelper.isFavoritesChat of the person's key (version 2, Save to Saved Messages).
        facts.saved = "saved".equals(chat);
        facts.hasText = bool(f, "words", false);
        facts.isText = "text".equals(kind);
        facts.hasLink = facts.hasText && bool(f, "link", false);
        facts.canReply = bool(f, "canWrite", true);
        facts.canEdit = bool(f, "editable", false);
        facts.canPin = true;
        facts.pinned = bool(f, "pinned", false);
        facts.canTranslate = facts.hasText && bool(f, "translates", false);
        facts.canReport = facts.group && !facts.own;
        final boolean here = "text".equals(kind) || bool(f, "here", false);
        facts.album = "album".equals(kind);
        facts.albumHere = facts.album && here;
        facts.fileHere = !facts.album && !"text".equals(kind) && here;
        // AirPhotoCopy.of: a picture whose bytes are here, asked only for one without words.
        facts.photoHere = "photo".equals(kind) && here && !facts.hasText;
        // KHANDAQ (version 3): AirMessagePopup.isPicture of a file here, not an album: a photo, or a video ("picture").
        facts.pictureHere = facts.fileHere && ("photo".equals(kind) || bool(f, "picture", false));
        final JsonObject album = f.has("album") ? f.getAsJsonObject("album") : new JsonObject();
        facts.albumWaiting = facts.album && bool(album, "waiting", false);
        facts.albumSavable = facts.album && bool(album, "savable", false);
        // MediaAlbumActions.putFacts: Cell.failedOurs and Cell.goingOurs, items of ours.
        facts.albumFailed = facts.album && facts.own && bool(album, "failed", false);
        facts.albumGoing = facts.album && facts.own && bool(album, "going", false);
        return facts;
    }

    private static String key(final AirMessageMenu.Item item)
    {
        switch (item)
        {
            case REPLY:
                return "reply";
            case EDIT:
                return "edit";
            case PIN:
                return "pin";
            case UNPIN:
                return "unpin";
            case COPY_TEXT:
                return "copyText";
            case COPY_CAPTION:
                return "copyCaption";
            case COPY_LINK:
                return "copyLink";
            case COPY_PHOTO:
                return "copyPhoto";
            case TRANSLATE:
                return "translate";
            case FORWARD:
                return "forward";
            case SAVE_TO_SAVED:
                return "saveToSaved";
            case SAVE_TO_PHONE:
                return "saveToPhone";
            case DOWNLOAD_ALL:
                return "downloadAll";
            case SAVE_ALL:
                return "saveAll";
            case SEND_AGAIN:
                return "sendAgain";
            case CANCEL_SENDING:
                return "cancelSending";
            case DELETE:
                return "delete";
            case REPORT:
                return "report";
            case SELECT:
            default:
                return "select";
        }
    }

    /** The mark of the log as AirTranscript and AirFileEntry give it to the popup. */
    private static AirConversationModel.EntryStatus status(final String mark)
    {
        switch (mark)
        {
            case "transit":
                return AirConversationModel.EntryStatus.TRANSIT;
            case "sending":
                return AirConversationModel.EntryStatus.SENDING;
            case "sent":
                return AirConversationModel.EntryStatus.SENT;
            case "delivered":
                return AirConversationModel.EntryStatus.DELIVERED;
            case "seen":
                return AirConversationModel.EntryStatus.SEEN;
            case "failed":
                return AirConversationModel.EntryStatus.FAILED;
            case "none":
            default:
                return AirConversationModel.EntryStatus.NONE;
        }
    }

    private static String state(final AirMessageMenu.FooterKind kind)
    {
        switch (kind)
        {
            case READ:
                return "read";
            case DELIVERED:
                return "delivered";
            case SENT:
                return "sent";
            case SENDING:
                return "sending";
            case NONE:
            default:
                return "none";
        }
    }

    private static String wordsKey(final AirMessageMenu.FooterWords words)
    {
        switch (words)
        {
            case SENDING:
                return "sending";
            case SENT:
                return "sent";
            case DELIVERED_TODAY:
                return "deliveredToday";
            case DELIVERED_YESTERDAY:
                return "deliveredYesterday";
            case DELIVERED_ON:
                return "deliveredOn";
            case DELIVERED:
                return "delivered";
            case READ_TODAY:
                return "readToday";
            case READ_YESTERDAY:
                return "readYesterday";
            case READ_ON:
                return "readOn";
            case READ:
                return "read";
            case NONE:
            default:
                return null;
        }
    }

    private static String dayKey(final AirMessageMenu.Day day)
    {
        switch (day)
        {
            case TODAY:
                return "today";
            case YESTERDAY:
                return "yesterday";
            case THIS_YEAR:
                return "thisYear";
            case EARLIER:
            default:
                return "otherYear";
        }
    }

    private static String local(final long atMs, final TimeZone zone)
    {
        final SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
        format.setTimeZone(zone);
        return format.format(new Date(atMs));
    }

    private static boolean bool(final JsonObject o, final String name, final boolean otherwise)
    {
        return o.has(name) ? o.get(name).getAsBoolean() : otherwise;
    }

    private static long number(final JsonObject o, final String name)
    {
        return o.has(name) ? o.get(name).getAsLong() : 0L;
    }

    private static String text(final JsonObject o, final String name)
    {
        return (o.has(name) && !o.get(name).isJsonNull()) ? o.get(name).getAsString() : null;
    }
}
