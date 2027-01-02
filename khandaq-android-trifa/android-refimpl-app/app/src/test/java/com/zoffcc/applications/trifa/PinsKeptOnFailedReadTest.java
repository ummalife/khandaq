package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.FriendList;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, H1): a pin goes only by what is known. A build of the chat list whose lists did not
 * all read (AirRepository.ListReads) keeps the pin of every chat it did not show; a pinned message whose read did not
 * go through (MessagePins.NotRead) keeps its pin and shows again once it reads. A build whose lists all went through,
 * and a read that found no message, take a pin away as before.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class PinsKeptOnFailedReadTest
{
    private static final String PERSON = "A1".repeat(32);
    private static final String STUDY = "5717d1".repeat(10) + "5717";

    private Context context;
    private SharedPreferences chats;

    @Before
    public void setUp()
    {
        context = ApplicationProvider.getApplicationContext();
        chats = ChatPins.prefs(context);
        chats.edit().clear().commit();
    }

    @After
    public void tearDown()
    {
        chats.edit().clear().commit();
    }

    /** The rows of a build that read the person and not the group: the person's row, then Saved Messages. */
    private static List<AirModel.Entry> rows(final Map<String, AirRepository.Source> sources)
    {
        final FriendList friend = new FriendList();
        friend.tox_public_key_string = PERSON;
        final String id = AirRepository.FRIEND_PREFIX + PERSON;
        sources.put(id, new AirRepository.Source(friend, null, null));
        final List<AirModel.Entry> entries = new ArrayList<>();
        entries.add(entry(id, AirModel.EntryKind.DIRECT));
        entries.add(entry(AirRepository.SAVED_ID, AirModel.EntryKind.SAVED));
        return entries;
    }

    private static AirModel.Entry entry(final String id, final AirModel.EntryKind kind)
    {
        return new AirModel.Entry(id, kind, "Row " + id, AirModel.Reach.DIRECT, "", AirModel.PreviewStyle.MESSAGE, null,
                                  "", 0L, 0, 0, false, null, AirModel.Tone.index(id));
    }

    /** The person pinned first, then the group: the group stands first. */
    private void pinBoth()
    {
        assertEquals(ChatPins.Toggle.PINNED, ChatPins.toggle(chats, ChatFavoritesHelper.friendKey(PERSON)));
        assertEquals(ChatPins.Toggle.PINNED, ChatPins.toggle(chats, ChatFavoritesHelper.groupKey(STUDY)));
    }

    @Test
    public void a_build_whose_lists_all_read_takes_away_the_pin_of_a_chat_that_is_gone()
    {
        pinBoth();
        final Map<String, AirRepository.Source> sources = new HashMap<>();
        final List<AirModel.Entry> entries = rows(sources);
        AirRepository.pinEntries(context, entries, sources, true);
        assertEquals(Collections.singletonList(ChatFavoritesHelper.friendKey(PERSON)), ChatPins.pinned(chats));
        assertEquals(1, entries.get(0).pinRank);
        assertEquals(AirModel.Entry.PIN_SAVED, entries.get(1).pinRank);
    }

    @Test
    public void a_build_whose_lists_did_not_all_read_keeps_the_pin_of_every_chat_it_did_not_show()
    {
        pinBoth();
        final Map<String, AirRepository.Source> sources = new HashMap<>();
        final List<AirModel.Entry> entries = rows(sources);
        AirRepository.pinEntries(context, entries, sources, false);
        assertEquals("nothing is known of the group: its pin stays",
                     Arrays.asList(ChatFavoritesHelper.groupKey(STUDY), ChatFavoritesHelper.friendKey(PERSON)),
                     ChatPins.pinned(chats));
        assertEquals("the person's row stands where its pin says", 2, entries.get(0).pinRank);
        assertEquals(AirModel.Entry.PIN_SAVED, entries.get(1).pinRank);

        // The next build reads all its lists, and the group is not among them: it is gone, and its pin with it.
        final List<AirModel.Entry> next = rows(sources);
        AirRepository.pinEntries(context, next, sources, true);
        assertEquals(Collections.singletonList(ChatFavoritesHelper.friendKey(PERSON)), ChatPins.pinned(chats));
        assertEquals(1, next.get(0).pinRank);
    }

    @Test
    public void a_pinned_message_whose_read_did_not_go_through_keeps_its_pin_and_shows_once_it_reads()
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        final String chat = MessagePins.directKey(PERSON);
        MessagePins.pin(prefs, chat, 41L);
        MessagePins.pin(prefs, chat, 57L);
        MessagePins.pin(prefs, chat, 63L);
        final List<Long> shown = MessagePins.resolve(prefs, chat, id -> {
            if (id == 57L)
            {
                throw new MessagePins.NotRead(new SQLException("disk I/O error"));
            }
            // 63 read, and it is not there: deleted.
            return id == 41L;
        });
        assertEquals("the plate shows what it can read", Collections.singletonList(41L), shown);
        assertEquals("the one not read keeps its pin, the one gone takes its pin away", Arrays.asList(41L, 57L),
                     MessagePins.pinnedIds(prefs, chat));
        assertEquals("the slot an earlier version reads holds the latest that stays", 57L,
                     prefs.getLong(chat, MessagePins.NONE));

        // It reads again: it shows again.
        assertEquals(Arrays.asList(41L, 57L), MessagePins.resolve(prefs, chat, id -> true));
    }

    @Test
    public void a_chat_whose_pinned_messages_do_not_read_keeps_every_pin_and_writes_nothing()
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        final String chat = MessagePins.groupKey(STUDY);
        MessagePins.pin(prefs, chat, 41L);
        MessagePins.pin(prefs, chat, 57L);
        final int commits = prefs.commits;
        assertEquals(Collections.emptyList(), MessagePins.resolve(prefs, chat, id -> {
            throw new MessagePins.NotRead(new SQLException("database is locked"));
        }));
        assertEquals(Arrays.asList(41L, 57L), MessagePins.pinnedIds(prefs, chat));
        assertEquals("nothing written", commits, prefs.commits);
    }
}
