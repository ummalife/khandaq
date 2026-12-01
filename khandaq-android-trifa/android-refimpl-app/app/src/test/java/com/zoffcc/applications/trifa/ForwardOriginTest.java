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

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/**
 * KHANDAQ (01.12.2026, inbox #113): the line of a forward that says whose a message was (FavoritesChatHelper). The title
 * of a group is written in Saved Messages, which stay on this device, and goes to nobody; a person is named by the name
 * they gave themselves (docs/NAMES.md 1).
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
    }

    @Test
    public void the_title_of_a_group_is_kept_here_and_goes_to_nobody()
    {
        final FavoritesChatHelper.ForwardText named = ofGroup(member("Bilal", WORDS));
        assertEquals(MARK + NameRules.isolate("Bilal") + DOT + NameRules.isolate(TITLE) + "\n" + WORDS, named.toSaved);
        assertEquals(MARK + "Bilal\n" + WORDS, named.toPeople);

        // An author without a name: people get the words alone.
        final FavoritesChatHelper.ForwardText nameless = ofGroup(member("", WORDS));
        assertEquals(MARK + TITLE + "\n" + WORDS, nameless.toSaved);
        assertEquals(WORDS, nameless.toPeople);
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
            // Saved Messages keep it as it lies.
            assertEquals(MARK + origin + "\n" + WORDS, text.toSaved);
            assertFalse(origin, text.toPeople.contains(TITLE));
            assertEquals(MARK + "Bilal\n" + WORDS, withoutIsolates(text.toPeople));
        }
        // A line that named the group only, by the title it has or had, whatever the title is made of.
        final GroupDB dotted = new GroupDB();
        dotted.group_identifier = GROUP.replace('5', '6');
        dotted.name = "Circle" + DOT + "reading";
        db.insertIntoGroupDB(dotted);
        for (final String title : new String[]{TITLE, dotted.name, "What it was called before"})
        {
            assertEquals(title, WORDS, ofSaved(MARK + title + "\n" + WORDS).toPeople);
        }
    }

    @Test
    public void a_line_of_one_name_goes_to_people_when_a_contact_is_called_so()
    {
        insertAmina();
        // A forward between two people named one person.
        assertEquals(MARK + "Amina\n" + WORDS, ofSaved(MARK + "Amina\n" + WORDS).toPeople);
        // The nickname they have here, which a version before wrote, and somebody who is no contact, or no more.
        assertEquals(WORDS, ofSaved(MARK + "Neighbour\n" + WORDS).toPeople);
        assertEquals(WORDS, ofSaved(MARK + "Zaynab\n" + WORDS).toPeople);
        insertPeer(BILAL, "Bilal");
        assertEquals("a member who is no contact: the line may be of a group called so", WORDS,
                     ofSaved(MARK + "Bilal\n" + WORDS).toPeople);
    }

    @Test
    public void a_member_is_named_to_people_by_the_name_they_gave_themselves()
    {
        insertAmina();
        insertPeer(BILAL, "Bilal");
        for (final String name : new String[]{"Bilal", "Amina"})
        {
            assertEquals(MARK + name + "\n" + WORDS, ofSaved(MARK + name + DOT + TITLE + "\n" + WORDS).toPeople);
        }
        // A member whom the group had no name for went by the nickname the contact has here, and could be kept by it.
        insertPeer(AMINA, "Neighbour");
        // Nor does a name nobody has now go: it may be a nickname the contact had.
        for (final String name : new String[]{"Neighbour", "Zaynab", ""})
        {
            assertEquals(name, WORDS, ofSaved(MARK + name + DOT + TITLE + "\n" + WORDS).toPeople);
        }
        assertEquals(WORDS, ofSaved(MARK + DOT.trim() + " " + TITLE + "\n" + WORDS).toPeople);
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
        assertEquals(MARK + "Bilal\n" + WORDS, toPeople(MARK + "Bilal\n" + MARK + TITLE + "\n" + WORDS));
    }

    @Test
    public void what_the_person_wrote_is_sent_as_it_is()
    {
        for (final String note : Arrays.asList(
                WORDS, "", "Tea" + DOT + "sugar", "a\n" + MARK + "b" + DOT + "c\nd", MARK + "Bilal" + DOT + TITLE,
                MARK + "Bilal" + DOT + TITLE + "\n \n", " " + MARK + "x" + DOT + "y\nz", "one\n\ntwo\n",
                "\u21AABilal" + DOT + TITLE + "\n" + WORDS))
        {
            assertEquals(note, note, toPeople(note));
        }
        // Only Saved Messages hold such lines of ours: in a chat with a person they are that person's words.
        final Message theirs = direct(AMINA, MARK + "Bilal" + DOT + "Chess\n" + WORDS);
        final FavoritesChatHelper.ForwardText text = FavoritesChatHelper.forwardText(
                context, Collections.singletonList(db.insertIntoMessage(theirs)), true);
        assertEquals(text.toSaved, text.toPeople);
        assertEquals(MARK + "Bilal" + DOT + "Chess\n" + WORDS, text.toPeople);
    }

    @Test
    public void a_person_is_named_by_the_name_they_gave_themselves()
    {
        insertAmina();
        final FavoritesChatHelper.ForwardText text = FavoritesChatHelper.forwardText(
                context, Collections.singletonList(db.insertIntoMessage(direct(AMINA, WORDS))), true);
        assertEquals(MARK + "Amina\n" + WORDS, text.toPeople);
        assertEquals(text.toPeople, text.toSaved);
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
        return FavoritesChatHelper.withoutGroupTitles(words, Collections.singleton(TITLE), people, people);
    }

    private FavoritesChatHelper.ForwardText ofGroup(final GroupMessage message)
    {
        return FavoritesChatHelper.forwardText(
                context, Collections.singletonList(db.insertIntoGroupMessage(message)), false);
    }

    private FavoritesChatHelper.ForwardText ofSaved(final String text)
    {
        return FavoritesChatHelper.forwardText(
                context, Collections.singletonList(db.insertIntoMessage(direct(FavoritesChatHelper.CHAT_ID, text))),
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

    private static Message direct(final String chat, final String words)
    {
        final Message message = new Message();
        message.tox_friendpubkey = chat;
        message.direction = FavoritesChatHelper.isFavoritesChat(chat) ? 1 : 0;
        message.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        message.text = words;
        return message;
    }

    private static String withoutIsolates(final String text)
    {
        return text.replace(String.valueOf(NameRules.FSI), "").replace(String.valueOf(NameRules.PDI), "");
    }
}
