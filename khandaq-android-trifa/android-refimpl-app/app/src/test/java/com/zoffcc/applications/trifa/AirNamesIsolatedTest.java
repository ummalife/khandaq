package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;

import com.zoffcc.applications.sorm.Message;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

import androidx.test.core.app.ApplicationProvider;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * UX-1 (task 13): a name, a group's name or a handle put into our words stands between FSI and PDI (docs/NAMES.md
 * §6.2), on the screen and in what TalkBack says, so that an Arabic name does not turn the line of an English or a
 * Russian interface, nor a Latin name the line of an Arabic one. Each place is read in the three languages, with the
 * words the app has for each.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AirNamesIsolatedTest
{
    /**
     * The folder of a language, then the name of somebody in another script, then a second member's, then the comma
     * TalkBack hears between two parts in that language (docs/SPOKEN.md).
     */
    private static final String[][] CASES = {
            {"values", "بلال رحمن", "يوسف", ", "},
            {"values-ru", "بلال رحمن", "يوسف", ", "},
            {"values-ar", "Bilal Rahman", "Yusuf", "\u060c "},
    };

    private static final String KEY = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";

    private static Map<Integer, String> stringNames;

    @Test
    public void each_language_says_it_in_words_of_its_own()
    {
        final String english = strings("values").get("chat_reply_header");
        assertEquals("In reply to %1$s", english);
        assertNotEquals(english, strings("values-ru").get("chat_reply_header"));
        assertNotEquals(english, strings("values-ar").get("chat_reply_header"));
    }

    @Test
    public void the_quote_of_a_reply_names_its_author_isolated()
    {
        for (final String[] c : CASES)
        {
            final String header = String.format(strings(c[0]).get("chat_reply_header"), NameRules.isolate(c[1]));
            assertEquals(c[0], header + c[3] + "See you at five",
                         AirTranscript.spokenQuote(language(c[0]), reply(c[1], "See you at five")));
        }
    }

    @Test
    public void an_entry_says_who_wrote_it_isolated_before_its_time_and_words()
    {
        for (final String[] c : CASES)
        {
            final Context context = language(c[0]);
            assertEquals(c[0], NameRules.isolate(c[1]) + c[3] + "9:41" + c[3] + "See you",
                         AirTranscript.spoken(context, c[1], "9:41", "", "See you", false,
                                              AirConversationModel.EntryStatus.NONE));
            final String quote = AirTranscript.spokenQuote(context, reply(c[2], "Are we on?"));
            assertEquals(c[0], NameRules.isolate(c[1]) + c[3] + "9:41" + c[3] + quote + c[3] + "See you",
                         AirTranscript.spoken(context, c[1], "9:41", quote, "See you", false,
                                              AirConversationModel.EntryStatus.NONE));
            assertTrue(c[0], quote.contains(NameRules.isolate(c[2])));
        }
    }

    @Test
    public void an_entry_without_an_author_says_no_marks_of_one()
    {
        final Context context = language("values");
        assertEquals("9:41, See you", AirTranscript.spoken(context, "", "9:41", "", "See you", false,
                                                          AirConversationModel.EntryStatus.NONE));
        assertEquals("9:41, See you", AirTranscript.spoken(context, null, "9:41", "", "See you", false,
                                                          AirConversationModel.EntryStatus.NONE));
    }

    @Test
    public void a_name_said_as_a_part_has_marks_only_when_there_is_one()
    {
        assertEquals(NameRules.isolate("بلال رحمن"), AirTranscript.spokenName("بلال رحمن"));
        assertEquals(NameRules.isolate("Bilal Rahman"), AirTranscript.spokenName("Bilal Rahman"));
        assertEquals("", AirTranscript.spokenName(""));
        assertEquals("", AirTranscript.spokenName("  "));
        assertEquals("", AirTranscript.spokenName(null));
    }

    @Test
    public void a_row_of_the_list_says_its_name_isolated_before_the_words_of_it()
    {
        for (final String[] c : CASES)
        {
            final AirModel.Entry row = new AirModel.Entry("g1", AirModel.EntryKind.GROUP, c[1], AirModel.Reach.group(6),
                                                          "Are we on?", AirModel.PreviewStyle.MESSAGE, null, "07:55",
                                                          0L, 0, 0, false, null, 0);
            final String online = String.format(Locale.ROOT, strings(c[0]).get("air_reach_group_online"), 6);
            assertEquals(c[0], NameRules.isolate(c[1]) + c[3] + online + c[3] + "Are we on?" + c[3] + "07:55",
                         AirUi.rowDescription(language(c[0]), row));
        }
    }

    @Test
    public void the_button_of_a_name_in_a_system_line_isolates_it()
    {
        for (final String[] c : CASES)
        {
            final Map<String, String> words = strings(c[0]);
            assertEquals(c[0], String.format(words.get("group_sys_open_member_menu"), NameRules.isolate(c[1])),
                         AirSystemLine.style(language(c[0])).buttonLabel(c[1]));
        }
    }

    @Test
    public void a_moderator_to_ask_stands_isolated_before_the_words_of_their_status()
    {
        for (final String[] c : CASES)
        {
            final Map<String, String> words = strings(c[0]);
            final String status = String.format(words.get("air_group_member_status_format"),
                                                words.get("air_group_role_moderator"), words.get("air_reach_live"));
            assertEquals(c[0], NameRules.isolate(c[1]) + c[3] + status,
                         AirGroupPanel.askLine(language(c[0]), member(c[1], AirGroupModel.ROLE_MODERATOR), 0L));
        }
    }

    /** The band says the group's name isolated; one that ends a sentence of its own still takes no second stop. */
    @Test
    public void an_isolated_group_name_that_ends_a_sentence_takes_no_second_stop()
    {
        final String[][] names = {
                {"Who answers?", " "},
                {"من يجيب؟", " "},
                {"Study circle", ". "},
                {"حلقة دراسية", ". "},
        };
        for (final String[] name : names)
        {
            final StringBuilder band = new StringBuilder(NameRules.isolate(name[0]));
            AirGroupPanel.appendSentence(band, "3 online", SpokenJoin.ENGLISH);
            assertEquals(name[0], NameRules.isolate(name[0]) + name[1] + "3 online", band.toString());
        }
    }

    /**
     * The entry of a file of a person names them in its note ("Waits for %s to accept it", "%s did not send it again"),
     * by the first word of the name the chat shows, isolated; a person without a name of their own by the label of
     * their key, whole ("Contact #7E8F90", not "Contact").
     */
    @Test
    public void a_file_of_a_person_names_them_isolated_in_its_note()
    {
        final String key = AirTranscript.personKey;
        final String name = AirTranscript.personName;
        try
        {
            final Message m = new Message();
            m.tox_friendpubkey = KEY;
            AirTranscript.personKey = KEY;
            for (final String[] c : CASES)
            {
                AirTranscript.personName = c[1];
                assertEquals(c[0], NameRules.isolate(c[1].split(" ")[0]), AirFileEntry.personInSentence(m));
            }
            final String label = HelperFriend.contact_fallback_label(KEY);
            assertEquals("Contact #7E8F90", label);
            AirTranscript.personName = label;
            assertEquals(NameRules.isolate(label), AirFileEntry.personInSentence(m));
            // A name told apart from another of the same name by the end of the key is a name: its first word.
            AirTranscript.personName = "Bilal #7E8F90";
            assertEquals(NameRules.isolate("Bilal"), AirFileEntry.personInSentence(m));
        }
        finally
        {
            AirTranscript.personKey = key;
            AirTranscript.personName = name;
        }
        final String entry = source("AirFileEntry.java");
        // Both notes name the person through it, and nothing cuts the name for a sentence around it.
        assertEquals(2, entry.split("personInSentence\\(m\\)", -1).length - 1);
        assertFalse(entry.contains("shortName(personName(m))"));
    }

    @Test
    public void a_member_in_the_list_of_mentions_is_said_with_name_and_handle_isolated()
    {
        assertEquals(NameRules.isolate("بلال رحمن") + ", " + NameRules.isolate("@بلال_رحمن"),
                     GroupMentionInputController.spokenMember("بلال رحمن", "بلال_رحمن", SpokenJoin.ENGLISH));
        assertEquals(NameRules.isolate("Bilal Rahman") + ", " + NameRules.isolate("@Bilal_Rahman"),
                     GroupMentionInputController.spokenMember("Bilal Rahman", "Bilal_Rahman", SpokenJoin.ENGLISH));
    }

    /**
     * Where a view says it, the source is read: the row of a member, the header of a chat, the title of a group, the
     * list of mentions, a file and an album in the conversation, and a hit of the search. KHANDAQ (task 19A, GRP-14):
     * a group's band is gone; its title says the line under the name.
     */
    @Test
    public void the_views_say_the_names_through_the_isolating_words()
    {
        final String file = source("AirFileEntry.java");
        assertTrue(file.contains(
                "append(sentence,authorinstanceofString?AirTranscript.spokenName((String)author):null,join);"));
        final String album = source("MediaAlbumUi.java");
        assertTrue(album.contains(
                "finalStringwho=(authorinstanceofString)?AirTranscript.spokenName((String)author):null;"));
        // KHANDAQ (inbox #171): and whom a forwarded album came from after the author, its name isolated too.
        assertTrue(album.contains("MediaAlbum.spoken(whoAndSaid,"));
        final String list = source("AirAdapter.java");
        assertTrue(list.contains(
                "itemView.setContentDescription(AirTranscript.spokenName(next.title)+comma+(next.author.isEmpty()?\"\""
                + ":NameRules.isolate(next.author)+comma)+next.snippet"));
        final String members = source("AirMemberRows.java");
        assertTrue(members.contains(
                "view.setContentDescription((member.self?title:NameRules.isolate(member.name))"
                + "+SpokenJoin.of(context).parts+status);"));
        final String chat = source("AirChatPanel.java");
        // KHANDAQ (task 31): the name, isolated before our words of presence and of the auto-delete timer.
        assertTrue(chat.contains("finalStringBuilderspoken=newStringBuilder(spokenPresence.isEmpty()&&"
                                 + "spokenTimer.isEmpty()?s.name:NameRules.isolate(s.name));"));
        assertTrue(chat.contains("finalStringstop=SpokenJoin.of(activity).sentences;"));
        assertTrue(chat.contains("spoken.append(stop).append(part);"));
        assertTrue(chat.contains("setDescription(profileTap,spoken.toString());"));
        final String group = source("AirGroupPanel.java");
        assertTrue(group.contains("finalStringBuildertitle=newStringBuilder(NameRules.isolate(s.title));"));
        assertTrue(group.contains("items[i]=askLine(activity,moderators.get(i),now);"));
        final String mentions = source("GroupMentionInputController.java");
        // KHANDAQ (PRS-01): and "online" after it while the dot stands on the tile.
        assertTrue(mentions.contains("finalStringspoken=spokenMember(displayName(member,handle),handle,join);"
                                     + "holder.itemView.setContentDescription(dot?spoken+join.parts"
                                     + "+context.getString(R.string.air_reach_live):spoken);"));
    }

    // ---- helpers ----

    private static MessageReplyHelper.ReplyMeta reply(final String name, final String words)
    {
        final MessageReplyHelper.ReplyMeta meta = new MessageReplyHelper.ReplyMeta();
        meta.senderName = name;
        meta.shownName = name;
        meta.previewText = words;
        return meta;
    }

    private static AirGroupModel.Member member(final String name, final int role)
    {
        return new AirGroupModel.Member(KEY, name, role, true, 0L, false);
    }

    /**
     * A context that speaks the language of {@code folder}. The app's own strings are not in Robolectric's
     * resources here (the unit tests do not include the Android resources), so they are read from the folder, the
     * words it lacks from values/, as Android falls back. SpokenJoinTest and SpokenPunctuationTest speak through it
     * too.
     */
    static Context language(final String folder)
    {
        final Map<String, String> words = strings(folder);
        final Context base = ApplicationProvider.getApplicationContext();
        final Resources real = base.getResources();
        final Resources resources = new Resources(real.getAssets(), real.getDisplayMetrics(), real.getConfiguration())
        {
            @Override
            public String getString(final int id)
            {
                return word(words, id);
            }

            @Override
            public String getString(final int id, final Object... args)
            {
                return String.format(Locale.ROOT, word(words, id), args);
            }
        };
        return new ContextWrapper(base)
        {
            @Override
            public Resources getResources()
            {
                return resources;
            }
        };
    }

    private static String word(final Map<String, String> words, final int id)
    {
        final String name = stringNames().get(id);
        assertNotNull("no string with id " + id, name);
        final String word = words.get(name);
        assertNotNull("no string " + name, word);
        return word;
    }

    private static synchronized Map<Integer, String> stringNames()
    {
        if (stringNames == null)
        {
            final Map<Integer, String> byId = new HashMap<>();
            for (final Field f : R.string.class.getFields())
            {
                if (Modifier.isStatic(f.getModifiers()) && f.getType() == int.class)
                {
                    try
                    {
                        byId.put(f.getInt(null), f.getName());
                    }
                    catch (IllegalAccessException e)
                    {
                        throw new AssertionError(e);
                    }
                }
            }
            stringNames = byId;
        }
        return stringNames;
    }

    /** The strings of a language: values/ first, then those of {@code folder} over them. */
    static Map<String, String> strings(final String folder)
    {
        final Map<String, String> out = new HashMap<>(folderStrings("values"));
        if (!"values".equals(folder))
        {
            out.putAll(folderStrings(folder));
        }
        return out;
    }

    private static Map<String, String> folderStrings(final String folder)
    {
        final File dir = file("src/main/res/" + folder);
        final File[] files = dir.listFiles((d, name) -> name.startsWith("strings") && name.endsWith(".xml"));
        assertNotNull(dir.getPath(), files);
        final Map<String, String> out = new HashMap<>();
        for (final File xml : files)
        {
            try
            {
                final NodeList nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml)
                                                             .getElementsByTagName("string");
                for (int i = 0; i < nodes.getLength(); i++)
                {
                    final Element element = (Element) nodes.item(i);
                    out.put(element.getAttribute("name"),
                            element.getTextContent().replace("\\'", "'").replace("\\\"", "\""));
                }
            }
            catch (Exception e)
            {
                throw new AssertionError(xml.getPath(), e);
            }
        }
        return out;
    }

    private static String source(final String name)
    {
        final File f = file("src/main/java/com/zoffcc/applications/trifa/" + name);
        try
        {
            return AntispamOnRequestTest.code(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8))
                                        .replaceAll("\\s+", "");
        }
        catch (IOException e)
        {
            throw new AssertionError(f.getPath(), e);
        }
    }

    /** Gradle runs unit tests from the module directory; an IDE may use the project root. */
    private static File file(final String name)
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + name);
            if (f.exists())
            {
                return f;
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
