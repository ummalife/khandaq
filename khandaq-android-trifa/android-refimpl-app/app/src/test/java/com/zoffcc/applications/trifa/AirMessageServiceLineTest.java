package com.zoffcc.applications.trifa;

import android.content.Context;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Collections;

import androidx.test.core.app.ApplicationProvider;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (wave 1, 01.12.2026): a service line of a group (#450) in the menu of a message: Copy Text, Translate,
 * Forward and the plate of a pinned message take its words as it is shown
 * (GroupMessageLayoutHelper.plainTextForMessage), through no parser of a message (NAMES.md 6.1), as the bar's Copy,
 * Forward to Saved Messages and the quote of a reply do; a member's message as before, without its quote's header and
 * mentions.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AirMessageServiceLineTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String BILAL = "B1B2C3D4B1B2C3D4B1B2C3D4B1B2C3D4B1B2C3D4B1B2C3D4B1B2C3D4B1B2C3D4";
    private static final String[] HOSTILE = {"www.evil.example", "[KQ|1|AAAA|0|Admin]x", "khandaq-location:1,2"};

    private Context context;
    private InMemoryOrma db;

    @Before
    public void setUp()
    {
        // The word for a header that names nobody is the app's (a unit test has no resources of the app).
        context = new GroupRelayedHistoryTest.AppStrings(ApplicationProvider.getApplicationContext());
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
    }

    @Test
    public void a_service_line_is_forwarded_in_its_words_whatever_a_name_in_it_looks_like()
    {
        boolean parserWouldChangeOne = false;
        for (final String hostile : HOSTILE)
        {
            final String stored = hostile + " joined the group";
            parserWouldChangeOne |= !stored.equals(GroupMentionHelper.cleanForClipboard(stored));
            final long id = db.insertIntoGroupMessage(GroupSystemLineTest.systemRow(stored));
            final FavoritesChatHelper.ForwardText text =
                    FavoritesChatHelper.forwardText(context, Collections.singletonList(id), false);
            assertEquals(stored, lastLine(text.toPeople));
            assertEquals(stored, lastLine(text.toSaved));
        }
        // The test tells the two apart: a parser of a message reads one of these lines as something else.
        assertTrue(parserWouldChangeOne);
    }

    @Test
    public void a_members_message_is_forwarded_as_before_without_its_mentions()
    {
        final String raw = GroupMentionHelper.MENTION_BLOCK_PREFIX + "x" + GroupMentionHelper.MENTION_BLOCK_SUFFIX
                           + "salam";
        final GroupMessage message = GroupSystemLineTest.systemRow(raw);
        message.tox_group_peer_pubkey = BILAL;
        message.tox_group_peername = "Bilal";
        final long id = db.insertIntoGroupMessage(message);
        final String forwarded =
                FavoritesChatHelper.forwardText(context, Collections.singletonList(id), false).toPeople;
        assertEquals("salam", lastLine(forwarded));
        assertTrue(forwarded, forwarded.contains("Bilal"));
    }

    @Test
    public void copy_translate_and_the_pinned_plate_take_a_group_rows_words_as_it_is_shown()
    {
        // Copy Text and Translate take the text the menu holds.
        final String popup = bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirMessagePopup.java"),
                                                    "static boolean openGroup("));
        assertTrue(popup.contains(bare("held.text = GroupMessageLayoutHelper.plainTextForMessage(context, m);")));
        assertFalse(popup.contains(bare("cleanForClipboard(m.text)")));
        // Forward to any chat.
        final String helper = ChatPinsTest.read(JAVA + "FavoritesChatHelper.java");
        final String forward = bare(ChatPinsTest.body(helper, "static ForwardText forwardText("));
        assertTrue(forward.contains(bare(": groupRow(context, orma.selectFromGroupMessage().idEq(id).get(0));")));
        assertTrue(forward.contains(bare("appendForwardText(toPeople, row.written(false, nobody));")));
        final String row = bare(ChatPinsTest.body(helper, "private static ForwardRow groupRow("));
        assertTrue(row.contains(bare("GroupMessageLayoutHelper.plainTextForMessage(context, m)")));
        assertFalse(row.contains("cleanForClipboard"));
        // The plate of a pinned message.
        final String plate = bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "GroupMessageListFragment.java"),
                                                    "public String wordsOf(final long id)"));
        assertTrue(plate.contains(bare(": GroupMessageLayoutHelper.plainTextForMessage(getContext(), m);")));
        assertFalse(plate.contains("cleanForClipboard"));
    }

    private static String lastLine(final String text)
    {
        return text.substring(text.lastIndexOf('\n') + 1);
    }

    private static String bare(final String source)
    {
        return ChatPinsTest.bare(source);
    }
}
