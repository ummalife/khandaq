package com.zoffcc.applications.trifa;

import android.content.Context;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (14.12.2026, inbox #146, docs/MESSAGE-MENU.md 2.2): Delete of a photo or a video takes the caption the chat
 * draws under it, from the menu (which puts the message into the selection, AirMessagePopup) and from Select alike,
 * in a chat with a person, Saved Messages and a group, as an album takes its own: the selection is widened before the
 * question (MediaAlbumActions.expandSelectionForDelete). Words that stand for themselves stay.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {NamesIncomingBypassTest.Tox.class})
public class CaptionDeleteTest
{
    private static final long T0 = 1_795_000_000_000L; // 2026-11-18, milliseconds
    private static final String A = "A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1";

    private Context context;
    private String gid;
    private String savedToxId;
    private MessageListFragment directShown;
    private GroupMessageListFragment groupShown;
    private List<Long> directSelection;
    private List<Long> groupSelection;

    @Before
    public void setUp()
    {
        context = ReplyCaptionTest.words(RuntimeEnvironment.getApplication());
        TrifaToxService.orma = new InMemoryOrma();
        savedToxId = TRIFAGlobals.global_my_toxid;
        directShown = MainActivity.message_list_fragment;
        groupShown = MainActivity.group_message_list_fragment;
        directSelection = new ArrayList<>(MainActivity.selected_messages);
        groupSelection = new ArrayList<>(MainActivity.selected_group_messages);
        MainActivity.selected_messages.clear();
        MainActivity.selected_group_messages.clear();
        TRIFAGlobals.global_my_toxid = ReplyCaptionTest.ME + "000000000000";
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x6E);
        NamesIncomingBypassTest.Tox.reset(146L, chatId);
        NamesIncomingBypassTest.Tox.member(3L, A, "Amina");
        gid = HelperGroup.tox_group_by_groupnum__wrapper(146L);
    }

    @After
    public void tearDown()
    {
        MainActivity.message_list_fragment = directShown;
        MainActivity.group_message_list_fragment = groupShown;
        MainActivity.selected_messages.clear();
        MainActivity.selected_messages.addAll(directSelection);
        MainActivity.selected_group_messages.clear();
        MainActivity.selected_group_messages.addAll(groupSelection);
        TrifaToxService.orma = null;
        TRIFAGlobals.global_my_toxid = savedToxId;
        NamesIncomingBypassTest.Tox.reset(-1L, new byte[32]);
    }

    @Test
    public void a_photo_of_a_person_goes_with_its_caption_and_words_of_their_own_stay()
    {
        // Ours and theirs, each a photo with the words under it; a video whose words came 6 s later; a file of words.
        showDirect(ReplyCaptionTest.directFile(10, "me", 0, "photo.jpg"),
                   ReplyCaptionTest.directText(11, "me", 1_000, "The sea this morning"),
                   ReplyCaptionTest.directFile(12, "A", 60_000, "clip.mp4"),
                   ReplyCaptionTest.directText(13, "A", 60_300, "Look at the waves"),
                   ReplyCaptionTest.directFile(14, "me", 120_000, "trip.mp4"),
                   ReplyCaptionTest.directText(15, "me", 126_000, "Six seconds later"),
                   ReplyCaptionTest.directFile(16, "me", 180_000, "report.pdf"),
                   ReplyCaptionTest.directText(17, "me", 180_500, "The report"));

        assertEquals(Arrays.asList(10L, 11L), deletedDirect(10L));
        assertEquals(Arrays.asList(12L, 13L), deletedDirect(12L));
        assertEquals("words 6 s after a video are a message of their own", Arrays.asList(14L), deletedDirect(14L));
        assertEquals("a file of words has no caption", Arrays.asList(16L), deletedDirect(16L));
        assertEquals("a caption picked goes alone", Arrays.asList(11L), deletedDirect(11L));
        // Select: the two photos picked, each with its caption, each once.
        assertEquals(Arrays.asList(10L, 12L, 11L, 13L), deletedDirect(10L, 12L));
        assertEquals(Arrays.asList(10L, 11L), deletedDirect(10L, 11L));
    }

    @Test
    public void a_photo_kept_in_saved_messages_goes_with_its_caption()
    {
        final Message photo = ReplyCaptionTest.directFile(20, "me", 0, "photo.jpg");
        final Message words = ReplyCaptionTest.directText(21, "me", 200, "Dates to buy");
        photo.tox_friendpubkey = FavoritesChatHelper.CHAT_ID;
        words.tox_friendpubkey = FavoritesChatHelper.CHAT_ID;
        showDirect(photo, words);
        assertEquals(Arrays.asList(20L, 21L), deletedDirect(20L));
    }

    @Test
    public void a_photo_of_a_group_goes_with_its_caption()
    {
        showGroup(groupFile(30, A, 0, "photo.jpg"), groupText(31, A, 300, "From the trip"),
                  groupFile(32, ReplyCaptionTest.ME, 60_000, "photo2.jpg"), groupText(33, ReplyCaptionTest.ME, 61_000, "Ours"),
                  groupText(34, A, 120_000, "A text alone"));

        assertEquals(Arrays.asList(30L, 31L), deletedGroup(30L));
        assertEquals(Arrays.asList(32L, 33L), deletedGroup(32L));
        assertEquals(Arrays.asList(34L), deletedGroup(34L));
        assertEquals(Arrays.asList(30L, 32L, 31L, 33L), deletedGroup(30L, 32L));
    }

    // ---- the selection a Delete takes ----

    private static List<Long> deletedDirect(final Long... picked)
    {
        MainActivity.selected_messages.clear();
        MainActivity.selected_messages.addAll(Arrays.asList(picked));
        MediaAlbumActions.expandSelectionForDelete();
        return new ArrayList<>(MainActivity.selected_messages);
    }

    private static List<Long> deletedGroup(final Long... picked)
    {
        MainActivity.selected_group_messages.clear();
        MainActivity.selected_group_messages.addAll(Arrays.asList(picked));
        MediaAlbumActions.expandSelectionForDelete();
        return new ArrayList<>(MainActivity.selected_group_messages);
    }

    // ---- a chat on screen ----

    private void showDirect(final Message... rows)
    {
        final MessageListFragment chat = new MessageListFragment();
        chat.adapter = new MessagelistAdapter(context, new ArrayList<>(Arrays.asList(rows)));
        MainActivity.message_list_fragment = chat;
    }

    private void showGroup(final GroupMessage... rows)
    {
        final GroupMessageListFragment group = new GroupMessageListFragment();
        group.adapter = new GroupMessagelistAdapter(context, new ArrayList<>(Arrays.asList(rows)));
        MainActivity.group_message_list_fragment = group;
    }

    private GroupMessage groupText(final long id, final String author, final long ms, final String words)
    {
        final GroupMessage m = new GroupMessage();
        m.id = id;
        m.group_identifier = gid;
        m.tox_group_peer_pubkey = author;
        m.direction = ReplyCaptionTest.ME.equals(author) ? 1 : 0;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = T0 + ms;
        m.rcvd_timestamp = T0 + ms;
        m.text = words;
        return m;
    }

    private GroupMessage groupFile(final long id, final String author, final long ms, final String name)
    {
        final GroupMessage m = groupText(id, author, ms, name);
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        return m;
    }
}
