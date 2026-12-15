package com.zoffcc.applications.trifa;

import android.content.Context;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.GroupPeerDB;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (01.12.2026, inbox #113): the line of a forward that says whose a message was (FavoritesChatHelper). The title
 * of a group is written in Saved Messages, which stay on this device, and goes to nobody; a person is named by the name
 * they gave themselves (docs/NAMES.md 1).
 * KHANDAQ (02.12.2026, inbox #113): one header, as the clients write it (tools/forwards/forward_vectors.json), and the
 * side and the line a forward kept in Saved Messages stands at.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ForwardOriginTest
{
    private static final String MARK = "\u21AA ";
    private static final String DOT = " \u00B7 ";
    private static final String AMINA = "A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4";
    private static final String BILAL = "B1B2C3D4B1B2C3D4B1B2C3D4B1B2C3D4B1B2C3D4B1B2C3D4B1B2C3D4B1B2C3D4";
    private static final String GROUP = "5717d1e05717d1e05717d1e05717d1e05717d1e05717d1e05717d1e05717d1e0";
    private static final String TITLE = "Study circle";
    private static final String WORDS = "The lesson is at nine.";
    /** The word for a header that names nobody, as Android writes it in English. */
    private static final String NOBODY = "Forwarded";

    private InMemoryOrma db;
    private Context context;

    @Before
    public void setUp()
    {
        context = new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication());
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        final GroupDB group = new GroupDB();
        group.group_identifier = GROUP;
        group.name = TITLE;
        db.insertIntoGroupDB(group);
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
        TRIFAGlobals.global_my_name = "";
    }

    @Test
    public void the_title_of_a_group_is_kept_here_and_goes_to_nobody()
    {
        final FavoritesChatHelper.ForwardText named = ofGroup(member("Bilal", WORDS));
        assertEquals(MARK + NameRules.isolate("Bilal") + DOT + NameRules.isolate(TITLE) + "\n" + WORDS, named.toSaved);
        assertEquals(MARK + NameRules.isolate("Bilal") + "\n" + WORDS, named.toPeople);
        // An author without a name: the label of their key (inbox #113).
        final String label = NameRules.isolate(HelperFriend.member_fallback_label(BILAL));
        final FavoritesChatHelper.ForwardText nameless = ofGroup(member("", WORDS));
        assertEquals(MARK + label + DOT + NameRules.isolate(TITLE) + "\n" + WORDS, nameless.toSaved);
        assertEquals(MARK + label + "\n" + WORDS, nameless.toPeople);
    }

    @Test
    public void a_message_of_saved_messages_goes_to_people_without_the_title_in_it()
    {
        insertPeer(BILAL, "Bilal");
        // As it is written now, and as it was before the names of a sentence were isolated.
        for (final String origin : new String[]{NameRules.isolate("Bilal") + DOT + NameRules.isolate(TITLE),
                                                "Bilal" + DOT + TITLE, "Bilal" + DOT + TITLE + DOT + "2"})
        {
            final FavoritesChatHelper.ForwardText text = ofSaved(MARK + origin + "\n" + WORDS);
            // Saved Messages keep whom it names and the group, written anew.
            assertTrue(origin, withoutIsolates(text.toSaved).startsWith(MARK + "Bilal" + DOT + TITLE));
            assertEquals(origin, WORDS, AirForward.words(text.toSaved));
            assertFalse(origin, text.toPeople.contains(TITLE));
            assertEquals(MARK + "Bilal\n" + WORDS, withoutIsolates(text.toPeople));
        }
        // A line that named the group only, by the title it has or had, whatever the title is made of: the words go
        // as of nobody, never as ours.
        final GroupDB dotted = new GroupDB();
        dotted.group_identifier = GROUP.replace('5', '6');
        dotted.name = "Circle" + DOT + "reading";
        db.insertIntoGroupDB(dotted);
        for (final String title : new String[]{TITLE, dotted.name, "What it was called before"})
        {
            assertEquals(title, MARK + NOBODY + "\n" + WORDS, ofSaved(MARK + title + "\n" + WORDS).toPeople);
        }
    }

    @Test
    public void a_line_of_one_name_goes_to_people_when_a_contact_is_called_so()
    {
        insertAmina();
        // A forward between two people named one person.
        assertEquals(MARK + NameRules.isolate("Amina") + "\n" + WORDS, ofSaved(MARK + "Amina\n" + WORDS).toPeople);
        // The nickname they have here, which a version before wrote, and somebody who is no contact, or no more.
        assertEquals(MARK + NOBODY + "\n" + WORDS, ofSaved(MARK + "Neighbour\n" + WORDS).toPeople);
        assertEquals(MARK + NOBODY + "\n" + WORDS, ofSaved(MARK + "Zaynab\n" + WORDS).toPeople);
        insertPeer(BILAL, "Bilal");
        assertEquals("a member who is no contact: the line may be of a group called so", MARK + NOBODY + "\n" + WORDS,
                     ofSaved(MARK + "Bilal\n" + WORDS).toPeople);
        // The label of a key is nobody's own name: it goes as it is, without the group.
        final String label = HelperFriend.member_fallback_label(BILAL);
        assertEquals(MARK + NameRules.isolate(label) + "\n" + WORDS,
                     ofSaved(MARK + label + DOT + TITLE + "\n" + WORDS).toPeople);
        assertEquals(MARK + NameRules.isolate(label) + "\n" + WORDS, ofSaved(MARK + label + "\n" + WORDS).toPeople);
    }

    @Test
    public void a_member_is_named_to_people_by_the_name_they_gave_themselves()
    {
        insertAmina();
        insertPeer(BILAL, "Bilal");
        for (final String name : new String[]{"Bilal", "Amina"})
        {
            assertEquals(MARK + NameRules.isolate(name) + "\n" + WORDS,
                         ofSaved(MARK + name + DOT + TITLE + "\n" + WORDS).toPeople);
        }
        // A member whom the group had no name for went by the nickname the contact has here, and could be kept by it.
        insertPeer(AMINA, "Neighbour");
        // Nor does a name nobody has now go: it may be a nickname the contact had.
        for (final String name : new String[]{"Neighbour", "Zaynab", ""})
        {
            assertEquals(name, MARK + NOBODY + "\n" + WORDS, ofSaved(MARK + name + DOT + TITLE + "\n" + WORDS).toPeople);
        }
        assertEquals(MARK + NOBODY + "\n" + WORDS, ofSaved(MARK + DOT.trim() + " " + TITLE + "\n" + WORDS).toPeople);
    }

    @Test
    public void every_line_of_origin_of_a_text_is_meant()
    {
        // Several messages forwarded at once were one text, an empty line between them.
        assertEquals(MARK + "Amina\nSalam\n\n" + MARK + "Bilal\n" + WORDS,
                     toPeople(MARK + "Amina" + DOT + TITLE + "\nSalam\n\n" + MARK + "Bilal" + DOT + TITLE + "\n"
                              + WORDS));
        // A message forwarded again had a line for each time.
        assertEquals(MARK + "Bilal\n" + MARK + "Amina\n" + WORDS,
                     toPeople(MARK + "Bilal\n" + MARK + "Amina" + DOT + TITLE + "\n" + WORDS));
        assertEquals(MARK + "Bilal\n" + MARK + NOBODY + "\n" + WORDS,
                     toPeople(MARK + "Bilal\n" + MARK + TITLE + "\n" + WORDS));
    }

    @Test
    public void what_the_person_wrote_is_sent_as_it_is()
    {
        for (final String note : Arrays.asList(
                WORDS, "", "Tea" + DOT + "sugar", "a\n" + MARK + "b" + DOT + "c\nd", MARK + "Bilal" + DOT + TITLE,
                MARK + "Bilal" + DOT + TITLE + "\n \n", " " + MARK + "x" + DOT + "y\nz", "one\n\ntwo\n",
                "↪Bilal" + DOT + TITLE + "\n" + WORDS))
        {
            assertEquals(note, note, toPeople(note));
        }
    }

    @Test
    public void a_forward_that_came_goes_under_the_one_it_came_from()
    {
        insertAmina();
        // Every header it came with goes (inbox #113, tools/forwards): what it says is the words of whoever sent it.
        final Message theirs = direct(AMINA, MARK + "Bilal" + DOT + "Chess\n" + MARK + "Omar\n" + WORDS);
        final FavoritesChatHelper.ForwardText text = FavoritesChatHelper.forwardText(
                context, db.insertIntoMessage(theirs), true);
        assertEquals(MARK + NameRules.isolate("Amina") + "\n" + WORDS, text.toPeople);
        assertEquals(text.toPeople, text.toSaved);
    }

    @Test
    public void a_person_is_named_by_the_name_they_gave_themselves()
    {
        insertAmina();
        final FavoritesChatHelper.ForwardText text = FavoritesChatHelper.forwardText(
                context, db.insertIntoMessage(direct(AMINA, WORDS)), true);
        assertEquals(MARK + NameRules.isolate("Amina") + "\n" + WORDS, text.toPeople);
        assertEquals(text.toPeople, text.toSaved);
        // One who gave themselves no name, or the word an app shows for whoever uses it: the label of their key.
        for (final String name : new String[]{"", "You", "Вы"})
        {
            final FriendList bilal = new FriendList();
            bilal.tox_public_key_string = BILAL;
            bilal.name = name;
            bilal.alias_name = "Brother";
            db = new InMemoryOrma();
            TrifaToxService.orma = db;
            db.insertIntoFriendList(bilal);
            assertEquals(name, MARK + NameRules.isolate(HelperFriend.contact_fallback_label(BILAL)) + "\n" + WORDS,
                         FavoritesChatHelper.forwardText(
                                 context, db.insertIntoMessage(direct(BILAL, WORDS)),
                                 true).toPeople);
        }
    }

    @Test
    public void our_own_message_goes_under_our_name_and_into_saved_messages_without_a_header()
    {
        TRIFAGlobals.global_my_name = "Yusuf";
        final Message ours = direct(AMINA, WORDS);
        ours.direction = 1;
        final FavoritesChatHelper.ForwardText text = FavoritesChatHelper.forwardText(
                context, db.insertIntoMessage(ours), true);
        assertEquals(MARK + NameRules.isolate("Yusuf") + "\n" + WORDS, text.toPeople);
        assertEquals(WORDS, text.toSaved);
        // A note of Saved Messages is ours too.
        assertEquals(MARK + NameRules.isolate("Yusuf") + "\n" + WORDS, ofSaved(WORDS).toPeople);
        assertEquals(WORDS, ofSaved(WORDS).toSaved);
        // No name of ours to write: a header that names nobody.
        TRIFAGlobals.global_my_name = "";
        assertEquals(MARK + NOBODY + "\n" + WORDS, FavoritesChatHelper.forwardText(
                context, db.insertIntoMessage(ours), true).toPeople);
    }

    /**
     * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): a forwarded file goes with the line a forward
     * of a text of its row writes, then the words of its caption: ours under our name, and into Saved Messages with its
     * caption alone; theirs under the name they gave themselves; a forward that came under the one it came from,
     * whatever its line says; a forward of ours with its line; a file kept in Saved Messages to people without the
     * group, a member's file there with it.
     */
    @Test
    public void a_forwarded_file_goes_with_the_line_a_text_of_its_row_writes()
    {
        insertAmina();
        insertPeer(BILAL, "Bilal");
        TRIFAGlobals.global_my_name = "Yusuf";
        final Message ours = file(AMINA);
        ours.direction = 1;
        FavoritesChatHelper.ForwardText line = FavoritesChatHelper.forwardLine(context, ours, null, "The sea");
        assertEquals(MARK + NameRules.isolate("Yusuf") + "\nThe sea", line.toPeople);
        assertEquals("ours into Saved Messages: no line, its caption goes as before", "", line.toSaved);
        // Theirs; a file with no words: the header alone.
        line = FavoritesChatHelper.forwardLine(context, file(AMINA), null, null);
        assertEquals(MARK + NameRules.isolate("Amina"), line.toPeople);
        assertEquals(MARK + NameRules.isolate("Amina"), line.toSaved);
        // A forward that came: the one it came from, never the name its line says.
        final Message came = direct(AMINA, MARK + "Forwarded from Omar\nThe sea");
        line = FavoritesChatHelper.forwardLine(context, file(AMINA), came, "The sea");
        assertEquals(MARK + NameRules.isolate("Amina") + "\nThe sea", line.toPeople);
        // A forward of ours goes on with its line: its first author stays.
        final Message sent = direct(AMINA, MARK + "Forwarded from Omar");
        sent.direction = 1;
        line = FavoritesChatHelper.forwardLine(context, ours, sent, null);
        assertEquals(MARK + NameRules.isolate("Omar"), line.toPeople);
        assertEquals(MARK + NameRules.isolate("Omar"), line.toSaved);
        // Kept in Saved Messages with its line: whom it names, the group in Saved Messages only.
        final Message kept = file(FavoritesChatHelper.CHAT_ID);
        line = FavoritesChatHelper.forwardLine(context, kept,
                                               direct(FavoritesChatHelper.CHAT_ID, MARK + "Bilal" + DOT + TITLE),
                                               "Our trip");
        assertEquals(MARK + NameRules.isolate("Bilal") + "\nOur trip", line.toPeople);
        assertEquals(MARK + NameRules.isolate("Bilal") + DOT + NameRules.isolate(TITLE) + "\nOur trip",
                     line.toSaved);
        // A file of our own kept there: ours to people, nothing into Saved Messages.
        line = FavoritesChatHelper.forwardLine(context, kept, null, null);
        assertEquals(MARK + NameRules.isolate("Yusuf"), line.toPeople);
        assertEquals("", line.toSaved);
        // A member's file of a group: the group into Saved Messages, and to nobody else.
        final GroupMessage theirs = member("Bilal", "photo.jpg");
        theirs.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        line = FavoritesChatHelper.forwardLine(context, theirs, null, null);
        assertEquals(MARK + NameRules.isolate("Bilal") + DOT + NameRules.isolate(TITLE), line.toSaved);
        assertEquals(MARK + NameRules.isolate("Bilal"), line.toPeople);
        // Each line reads as one, the words of its caption after its header.
        assertEquals("Our trip", AirForward.ofLine(line(kept, "Our trip")).words);
        assertEquals("", AirForward.ofLine(line(kept, null)).words);
    }

    @Test
    public void the_word_for_you_is_shown_and_never_written()
    {
        // The line over a forward of ours that an older version wrote says it.
        assertEquals("Forwarded from you", line(AirForward.Line.Kind.YOU, "", null));
        // What the app says for us over a forward, in every language it has; and the word an older version wrote.
        final List<String> forYou = wordsOfTheApp("chat_forwarded_from_you");
        final List<String> us = wordsOfTheApp("forward_source_you");
        // One a language the app offers (values/ is English), whichever languages offered.json lists.
        assertEquals(forYou.toString(), AppLanguageList.OFFERED.length, forYou.size());
        assertEquals(us.toString(), AppLanguageList.OFFERED.length, us.size());
        insertAmina();
        insertPeer(BILAL, "Bilal");
        final List<FavoritesChatHelper.ForwardText> sent = new ArrayList<>();
        for (final String ourName : new String[]{"Yusuf", "", "You", "Вы"})
        {
            TRIFAGlobals.global_my_name = ourName;
            for (final String text : new String[]{WORDS, MARK + "Вы\n" + WORDS,
                                                  MARK + "Forwarded from You\n" + WORDS})
            {
                final Message ours = direct(AMINA, text);
                ours.direction = 1;
                sent.add(FavoritesChatHelper.forwardText(context, db.insertIntoMessage(ours),
                                                         true));
                sent.add(ofSaved(text));
                final GroupMessage oursInGroup = member("", text);
                oursInGroup.direction = 1;
                sent.add(ofGroup(oursInGroup));
                // Theirs, with the word an older client of theirs wrote for them.
                sent.add(FavoritesChatHelper.forwardText(
                        context, db.insertIntoMessage(direct(AMINA, text)), true));
                sent.add(ofGroup(member("Bilal", text)));
            }
        }
        for (final FavoritesChatHelper.ForwardText one : sent)
        {
            for (final String written : new String[]{one.toPeople, one.toSaved})
            {
                assertTrue(written, written.endsWith(WORDS));
                final String header = withoutIsolates(written.substring(0, written.length() - WORDS.length()));
                for (final String words : forYou)
                {
                    assertFalse(written, header.contains(words));
                }
                final AirForward forward = AirForward.of(written);
                if (forward != null)
                {
                    assertFalse(written, AirForward.isSelf(forward.said.get(0).name));
                    assertFalse(written, us.contains(forward.said.get(0).name));
                }
            }
        }
    }

    @Test
    public void a_service_line_and_an_author_nobody_confirmed_go_as_of_nobody()
    {
        final FavoritesChatHelper.ForwardText line = FavoritesChatHelper.forwardText(context,
                db.insertIntoGroupMessage(inGroup(GroupSystemLineTest.systemRow("Amina joined the group"))), false);
        assertEquals(MARK + NOBODY + "\nAmina joined the group", line.toPeople);
        assertEquals(MARK + NOBODY + DOT + NameRules.isolate(TITLE) + "\nAmina joined the group", line.toSaved);
    }

    @Test
    public void a_kept_forward_stands_at_the_side_of_whom_it_names_and_in_their_run()
    {
        final Message amina = direct(FavoritesChatHelper.CHAT_ID, MARK + "Amina\n" + WORDS);
        final Message bilal = direct(FavoritesChatHelper.CHAT_ID, MARK + "Bilal" + DOT + TITLE + "\n" + WORDS);
        final Message again = direct(FavoritesChatHelper.CHAT_ID, MARK + "Amina\nSalam");
        final Message note = direct(FavoritesChatHelper.CHAT_ID, WORDS);
        final Message ourOwn = direct(FavoritesChatHelper.CHAT_ID, MARK + "You\n" + WORDS);
        assertFalse(AirTranscript.ours(amina));
        assertFalse(AirTranscript.ours(bilal));
        assertTrue(AirTranscript.ours(note));
        assertTrue(AirTranscript.ours(ourOwn));
        assertEquals("", AirTranscript.directRunKey(note).author);
        assertEquals("", AirTranscript.directRunKey(ourOwn).author);
        assertEquals(AirTranscript.directRunKey(amina).author, AirTranscript.directRunKey(again).author);
        assertNotEquals(AirTranscript.directRunKey(amina).author, AirTranscript.directRunKey(bilal).author);
        // Elsewhere the side is the message's: a forward of ours stands at our side.
        final Message sent = direct(AMINA, MARK + "Bilal\n" + WORDS);
        sent.direction = 1;
        assertTrue(AirTranscript.ours(sent));
        assertFalse(AirTranscript.ours(direct(AMINA, MARK + "You\n" + WORDS)));
    }

    @Test
    public void the_line_over_a_forward_says_whom_its_header_names()
    {
        final java.util.function.Supplier<String> label = () -> "Member #B1B2C3";
        assertEquals("Forwarded from " + NameRules.isolate("Amina"), line(AirForward.Line.Kind.SAID, "Amina", null));
        assertEquals("Forwarded from " + NameRules.isolate("Amina") + DOT + NameRules.isolate(TITLE),
                     line(AirForward.Line.Kind.SAID, "Amina", TITLE));
        assertEquals(NOBODY, line(AirForward.Line.Kind.SAID, "", null));
        assertEquals(NOBODY + DOT + NameRules.isolate(TITLE), line(AirForward.Line.Kind.SAID, "", TITLE));
        assertEquals("Forwarded from " + NameRules.isolate("Bilal"), line(AirForward.Line.Kind.AUTHOR, "Bilal", null));
        assertEquals("Forwarded from " + NameRules.isolate("Member #B1B2C3"),
                     AirTranscript.forwardLine(context, new AirForward.Line(AirForward.Line.Kind.AUTHOR_LABEL, "", null),
                                               label));
        assertEquals("Forwarded from you", line(AirForward.Line.Kind.YOU, "", null));
    }

    // ---- helpers ----

    /** A contact with a nickname of this device's own. */
    private void insertAmina()
    {
        final FriendList amina = new FriendList();
        amina.tox_public_key_string = AMINA;
        amina.name = "Amina";
        amina.alias_name = "Neighbour";
        db.insertIntoFriendList(amina);
    }

    private void insertPeer(final String key, final String name)
    {
        final GroupPeerDB peer = new GroupPeerDB();
        peer.group_identifier = GROUP;
        peer.tox_group_peer_pubkey = key;
        peer.peer_name = name;
        db.insertIntoGroupPeerDB(peer);
    }

    private static String toPeople(final String words)
    {
        final HashSet<String> people = new HashSet<>(Arrays.asList("Amina", "Bilal"));
        return FavoritesChatHelper.withoutGroupTitles(words, Collections.singleton(TITLE), people, people, NOBODY);
    }

    private FavoritesChatHelper.ForwardText ofGroup(final GroupMessage message)
    {
        return FavoritesChatHelper.forwardText(
                context, db.insertIntoGroupMessage(message), false);
    }

    private FavoritesChatHelper.ForwardText ofSaved(final String text)
    {
        return FavoritesChatHelper.forwardText(
                context, db.insertIntoMessage(direct(FavoritesChatHelper.CHAT_ID, text)),
                true);
    }

    private static GroupMessage member(final String name, final String words)
    {
        final GroupMessage message = GroupSystemLineTest.systemRow(words);
        message.group_identifier = GROUP;
        message.tox_group_peer_pubkey = BILAL;
        message.tox_group_peername = name;
        return message;
    }

    private static GroupMessage inGroup(final GroupMessage message)
    {
        message.group_identifier = GROUP;
        return message;
    }

    private String line(final AirForward.Line.Kind kind, final String name, final String group)
    {
        return AirTranscript.forwardLine(context, new AirForward.Line(kind, name, group), () -> "");
    }

    /** The line of a forward of {@code file} to people, with {@code words}. */
    private String line(final Message file, final String words)
    {
        return FavoritesChatHelper.forwardLine(context, file, null, words).toPeople;
    }

    /** A file of the chat {@code chat}, theirs (ours in Saved Messages). */
    private static Message file(final String chat)
    {
        final Message file = direct(chat, "photo.jpg");
        file.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        return file;
    }

    private static Message direct(final String chat, final String words)
    {
        final Message message = new Message();
        message.tox_friendpubkey = chat;
        message.direction = FavoritesChatHelper.isFavoritesChat(chat) ? 1 : 0;
        message.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        message.text = words;
        return message;
    }

    /** What the string {@code name} says in each language of the app that has it (res/values*). */
    private static List<String> wordsOfTheApp(final String name)
    {
        final Pattern string = Pattern.compile("<string name=\"" + Pattern.quote(name) + "\">([^<]*)</string>");
        final List<String> words = new ArrayList<>();
        final File[] folders = new File("src/main/res").listFiles((dir, folder) -> folder.startsWith("values"));
        assertTrue("the app's strings are read from the module: " + new File("src/main/res").getAbsolutePath(),
                   folders != null && folders.length > 0);
        for (final File folder : folders)
        {
            final File strings = new File(folder, "strings.xml");
            if (!strings.isFile())
            {
                continue;
            }
            try
            {
                final Matcher found = string.matcher(new String(Files.readAllBytes(strings.toPath()),
                                                                StandardCharsets.UTF_8));
                while (found.find())
                {
                    words.add(found.group(1));
                }
            }
            catch (final java.io.IOException e)
            {
                throw new AssertionError(e);
            }
        }
        return words;
    }

    private static String withoutIsolates(final String text)
    {
        return text.replace(String.valueOf(NameRules.FSI), "").replace(String.valueOf(NameRules.PDI), "");
    }
}
