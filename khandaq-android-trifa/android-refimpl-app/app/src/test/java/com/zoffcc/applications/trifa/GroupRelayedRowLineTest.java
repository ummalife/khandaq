package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (owner, D3 of 22.12.2026; GRP-29, DESIGN-ngc-signed-history-sync.md section 13): the line over the bubble of
 * a group's row that names nobody, against the cases the clients share, read from the repository
 * (tools/relayed-rows/relayed_row_vectors.json), never from a copy, in this app's English and Russian; then where the
 * holders of a text and a file put it. What such a row is in a chat, with the names a phone has, is in
 * GroupRelayedHistoryTest.
 */
public class GroupRelayedRowLineTest
{
    private static final String VECTORS = "../../../tools/relayed-rows/relayed_row_vectors.json";
    private static final String RES = "src/main/res/";
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String[] LANGUAGES = {"en", "ru"};
    private static final String[] WORDS = {"claimedVia", "notConfirmedVia", "notConfirmed", "claimedViaSpoken",
                                           "notConfirmedViaSpoken"};
    private static final String AMINA = "0A0A0A0A0A0A0A0A0A0A0A0A0A0A0A0A0A0A0A0A0A0A0A0A0A0A0A0A0AA1B2C3";
    private static final String YUSUF = "0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0BD4E5F6";
    private static final String OURS = "0C0C0C0C0C0C0C0C0C0C0C0C0C0C0C0C0C0C0C0C0C0C0C0C0C0C0C0C0CE1E2E3";

    @Test
    public void every_case_of_the_relayed_row_line() throws IOException
    {
        final JsonArray cases = vectors().getAsJsonArray("cases");
        assertEquals(18, cases.size());
        for (final JsonElement e : cases)
        {
            final JsonObject one = e.getAsJsonObject();
            final String says = one.get("case").getAsString();
            final Map<String, GroupRelayedRowLine.Known> known = new HashMap<>();
            for (final Map.Entry<String, JsonElement> member : one.getAsJsonObject("known").entrySet())
            {
                final JsonObject of = member.getValue().getAsJsonObject();
                known.put(member.getKey(), new GroupRelayedRowLine.Known(text(of, "alias"), text(of, "name")));
            }
            for (final String language : LANGUAGES)
            {
                // "came", the name the row came with, is no input: it counts for nothing (section 13, rule 3).
                final GroupRelayedRowLine line =
                        GroupRelayedRowLine.of(one.get("proved").getAsBoolean(), text(one, "claims"), text(one, "via"),
                                               text(one, "ours"), known::get, words(language));
                assertEquals(says, one.get("shows").getAsString(), shows(line.shows));
                assertEquals(says, text(one, "name"), line.name);
                assertEquals(says + " " + language, inLanguage(one, "line", language), line.line);
                assertEquals(says + " " + language, inLanguage(one, "spoken", language), line.spoken);
            }
        }
    }

    @Test
    public void the_words_are_those_of_the_vectors() throws IOException
    {
        final JsonObject vectors = vectors();
        final JsonObject keys = vectors.getAsJsonObject("keys");
        for (final String language : LANGUAGES)
        {
            final Map<String, String> strings = strings(language);
            final JsonObject words = vectors.getAsJsonObject("words").getAsJsonObject(language);
            for (final String what : WORDS)
            {
                final String key = keys.get(what).getAsString();
                assertNotNull(language + " " + key, strings.get(key));
                assertEquals(language + " " + key, words.get(what).getAsString(),
                             strings.get(key).replaceAll("%(\\d)\\$s", "%$1"));
            }
        }
        // Every language of the app has the four new lines, each with the places of the English, and the line of the
        // old marker over a row that names nobody is gone from all of them.
        final Pattern place = Pattern.compile("%\\d\\$s");
        final Map<String, String> english = strings("en");
        int languages = 0;
        for (final File folder : folders())
        {
            final Map<String, String> strings = AirNamesIsolatedTest.strings(folder.getName());
            for (final String what : new String[]{"claimedVia", "notConfirmedVia", "claimedViaSpoken",
                                                  "notConfirmedViaSpoken"})
            {
                final String key = keys.get(what).getAsString();
                final String said = strings.get(key);
                assertNotNull(folder.getName() + " " + key, said);
                assertEquals(folder.getName() + " " + key, places(place, english.get(key)), places(place, said));
            }
            assertFalse(folder.getName(), strings.containsKey("group_msg_relayed_unattributed"));
            languages++;
        }
        assertEquals(37, languages);
    }

    @Test
    public void a_row_its_author_relayed_is_theirs_and_one_kept_before_05_12_still_names_nobody()
    {
        final Map<String, GroupRelayedRowLine.Known> known = new HashMap<>();
        known.put(AMINA, new GroupRelayedRowLine.Known(null, "Amina"));
        known.put(YUSUF, new GroupRelayedRowLine.Known(null, "Yusuf"));
        final GroupRelayedRowLine.Words english = words("en");
        // The rule (vectors, case 1): a row relayed by the author it claims is theirs, in any case of the key.
        assertEquals(GroupRelayedRowLine.Shows.AUTHOR,
                     GroupRelayedRowLine.of(false, AMINA, AMINA.toLowerCase(Locale.ROOT), OURS, known::get,
                                            english).shows);
        // Since 05.12.2026 such a row is named as it comes (K-01), whatever the gate decided of its signature.
        for (final NgcHistoryDowngradePolicy.Decision decision : NgcHistoryDowngradePolicy.Decision.values())
        {
            assertEquals(decision.name(), TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS.value,
                         GroupTextAttribution.syncTypeOfRelayedText(decision, true));
        }
        // One kept before that without its author's name says what it said, with no member (main, 23.12.2026).
        final GroupRelayedRowLine stored = GroupRelayedRowLine.ofStored(AMINA, AMINA, OURS, known::get, english);
        assertEquals(GroupRelayedRowLine.Shows.NOT_CONFIRMED, stored.shows);
        assertEquals("Author not confirmed", stored.line);
        assertEquals("Author not confirmed", stored.spoken);
        assertNull(stored.name);
        // Any other row kept so says the line of the rule.
        final GroupRelayedRowLine relayed = GroupRelayedRowLine.ofStored(AMINA, YUSUF, OURS, known::get, english);
        assertEquals(GroupRelayedRowLine.Shows.CLAIMED_VIA, relayed.shows);
        assertEquals(NameRules.isolate("Amina") + "? (via " + NameRules.isolate("Yusuf") + ")", relayed.line);
        assertEquals(GroupRelayedRowLine.Shows.NOT_CONFIRMED,
                     GroupRelayedRowLine.ofStored(AMINA, null, OURS, known::get, english).shows);
    }

    @Test
    public void the_holders_of_a_text_and_a_file_put_the_line_in_the_meta_and_speak_it()
    {
        // The entry of a text: the line and what TalkBack says, in the meta of the bubble, never in a member's tone.
        final String entry = branch(body(code("GroupMessageListHolder_text_incoming_not_read.java"),
                                         "private void bindEntry("),
                                    "if (should_hide_claimed_author(false, m))");
        assertTrue(entry, entry.contains(bare("final GroupRelayedRowLine relayed = "
                                              + "GroupRelayedRowLine.ofRow(context, m, peerPubkey);")));
        assertTrue(entry.contains(bare("entry.author = relayed.line;")));
        assertTrue(entry.contains(bare("entry.authorSpoken = relayed.spoken;")));
        assertTrue(entry.contains(bare("entry.authorColor = AirUi.color(context, R.color.kq_bubble_other_meta);")));
        assertFalse(entry, entry.contains("tone") || entry.contains("Tone"));

        // The holder of a file puts the line and its words on the name; the entry takes both, in the meta, with no
        // role and no tone.
        final String file = code("GroupMessageListHolder_file_incoming_state_cancel.java");
        assertTrue(file.contains(bare("GroupRelayedRowLine.ofRow(context, m, message__tox_peerpubkey);")));
        assertTrue(file.contains(bare("peer_name_text.setText(relayed.line);")));
        assertTrue(file.contains(bare("peer_name_text.setContentDescription(relayed.spoken);")));
        final String bindGroup = body(code("AirFileEntry.java"), "static void bindGroup(");
        final String relayed = branch(bindGroup, "if (GroupMessageListHolder_text_incoming_not_read"
                                                 + ".should_hide_claimed_author(false, m))");
        assertTrue(relayed, relayed.contains(bare("views.peerName.getContentDescription()")));
        assertTrue(relayed.contains(bare("full = spoken.toString();")));
        assertFalse(relayed, relayed.contains("color") || relayed.contains("role") || relayed.contains("Tone"));

        // The old marker's line is shown nowhere any more.
        for (final String name : new String[]{"GroupMessageListHolder_text_incoming_not_read.java",
                                              "GroupMessageListHolder_file_incoming_state_cancel.java",
                                              "AirFileEntry.java"})
        {
            assertFalse(name, code(name).contains("group_msg_relayed_unattributed"));
        }
    }

    /**
     * KHANDAQ (GRP-29, rule 5, 23.12.2026): the notes of a file that name nobody are in every language of the app,
     * each in its own words and with no place for a name; the gallery, a tap in it and a search take the author and the
     * sender that name nobody (what each says: GroupRelayedHistoryTest).
     */
    @Test
    public void the_notes_that_name_nobody_are_in_every_language_and_the_gallery_and_a_search_take_them()
    {
        final String[] keys = {"air_file_stopped_sender_offline", "air_file_stopped_silence",
                               "air_file_not_sent_again"};
        final Map<String, String> english = strings("en");
        assertEquals("Its sender is offline. Download it again when they are back.", english.get(keys[0]));
        assertEquals("Nothing came from its sender for a minute.", english.get(keys[1]));
        assertEquals("Its sender did not send it again. It may no longer be on their device.", english.get(keys[2]));
        final Map<String, String> russian = strings("ru");
        assertEquals("Отправитель не в сети. Скачайте снова, когда он вернётся в сеть.", russian.get(keys[0]));
        assertEquals("От отправителя ничего не приходило целую минуту.", russian.get(keys[1]));
        assertEquals("Отправитель не прислал файл снова. Возможно, его уже нет на устройстве.", russian.get(keys[2]));
        int languages = 0;
        for (final File folder : folders())
        {
            final String name = folder.getName();
            final Map<String, String> strings = AirNamesIsolatedTest.strings(name);
            for (final String key : keys)
            {
                final String said = strings.get(key);
                assertNotNull(name + " " + key, said);
                assertFalse(name + " " + key, said.contains("%"));
                // Its own words, not the English a language without them falls back to, nor those by name.
                assertTrue(name + " " + key, "values".equals(name) || !said.equals(english.get(key)));
                assertFalse(name + " " + key, said.equals(strings.get(key + "_format")));
            }
            languages++;
        }
        assertEquals(37, languages);

        // The gallery: the author of an item, which it shows and TalkBack says, and a tap on a file whose sender is
        // offline.
        assertTrue(body(code("ChatGalleryRead.java"), "private static Item groupItem(")
                           .contains(bare("b.author = groupAuthor(context, g);")));
        final String gallery = code("ChatMediaGalleryActivity.java");
        assertTrue(gallery.contains(bare("row.setContentDescription(join(SpokenJoin.of(row.getContext()), "
                                         + "kindWords(item), stateWords(item), file ? item.kindAndSize : length, "
                                         + "entry.day, item.time, item.author));")));
        final String download = body(gallery, "private void download(");
        assertTrue(branch(download, "if (!HelperGroup.is_group_message_sender_online(g))")
                           .contains(bare("sayOver(senderOfflineWords(this, g));")));
        // A search: the title of a group's message found.
        assertTrue(body(code("GlobalSearchActivity.java"), "private List<Row> buildResults(")
                           .contains(bare("final String name = groupMessageTitle(this, "
                                          + "groupNames.get(gm.group_identifier), gm);")));
    }

    // ---- helpers ----

    private static JsonObject vectors() throws IOException
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        return JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                         .getAsJsonObject();
    }

    private static GroupRelayedRowLine.Words words(final String language)
    {
        final Map<String, String> s = strings(language);
        return new GroupRelayedRowLine.Words(s.get("air_group_author_claimed_via"),
                                             s.get("air_group_author_unconfirmed_via"),
                                             s.get("air_group_author_unconfirmed"),
                                             s.get("air_group_author_claimed_via_spoken"),
                                             s.get("air_group_author_unconfirmed_via_spoken"),
                                             s.get("name_fallback_member"));
    }

    private static Map<String, String> strings(final String language)
    {
        return AirNamesIsolatedTest.strings("en".equals(language) ? "values" : "values-" + language);
    }

    /** The folders of the app's languages: values and each values-* with the strings of the redesign. */
    private static File[] folders()
    {
        final File res = new File(RES).exists() ? new File(RES) : new File("app/" + RES);
        final File[] folders = res.listFiles(
                (dir, name) -> name.startsWith("values") && new File(new File(dir, name), "strings_air.xml").isFile());
        assertNotNull(folders);
        return folders;
    }

    /** The places of the names in a line, in any order a language puts them. */
    private static String places(final Pattern place, final String text)
    {
        final List<String> out = new ArrayList<>();
        final Matcher m = place.matcher(text);
        while (m.find())
        {
            out.add(m.group());
        }
        Collections.sort(out);
        return out.toString();
    }

    private static String shows(final GroupRelayedRowLine.Shows shows)
    {
        switch (shows)
        {
            case AUTHOR:
                return "author";
            case CLAIMED_VIA:
                return "claimedVia";
            case NOT_CONFIRMED_VIA:
                return "notConfirmedVia";
            default:
                return "notConfirmed";
        }
    }

    private static String text(final JsonObject one, final String field)
    {
        final JsonElement e = one.get(field);
        return (e == null || e.isJsonNull()) ? null : e.getAsString();
    }

    private static String inLanguage(final JsonObject one, final String field, final String language)
    {
        final JsonElement e = one.get(field);
        return (e == null || e.isJsonNull()) ? null : e.getAsJsonObject().get(language).getAsString();
    }

    private static String code(final String name)
    {
        final File file = new File(JAVA + name).exists() ? new File(JAVA + name) : new File("app/" + JAVA + name);
        try
        {
            return bare(AntispamOnRequestTest.code(new String(Files.readAllBytes(file.toPath()),
                                                              StandardCharsets.UTF_8)));
        }
        catch (IOException e)
        {
            throw new AssertionError(name, e);
        }
    }

    /** What stands between the brace after {@code head} and the brace that closes it. */
    private static String body(final String text, final String head)
    {
        final String at = bare(head);
        final int from = text.indexOf(at);
        assertTrue(head + " not found", from >= 0);
        final int open = text.indexOf('{', from + at.length() - 1);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (c == '{')
            {
                depth++;
            }
            else if (c == '}' && --depth == 0)
            {
                return text.substring(open + 1, i);
            }
        }
        throw new AssertionError(head + " has no end");
    }

    /** The block of an if: its condition must stand once in the text. */
    private static String branch(final String text, final String condition)
    {
        final String at = bare(condition);
        assertEquals(condition, text.indexOf(at), text.lastIndexOf(at));
        return body(text, condition);
    }

    private static String bare(final String source)
    {
        return source.replaceAll("\\s+", "");
    }
}
