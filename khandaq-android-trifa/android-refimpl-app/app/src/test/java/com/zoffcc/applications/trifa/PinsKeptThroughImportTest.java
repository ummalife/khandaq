package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.FriendList;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, H1b): an import over a profile wipes the tables of its chats, and a start loads them
 * again from toxcore (ImportHold). A build of the chat list in between finds none of them, and none is known to be
 * gone: every chat pin stays. The mark is read from its file, so a start after the process ended keeps them too. Once a
 * start loaded the chats, when there are none too, a build takes away the pin of a chat that is not among them.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class PinsKeptThroughImportTest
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
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit();
    }

    @After
    public void tearDown()
    {
        ChatPins.prefs(context).edit().clear().commit();
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit();
    }

    /** The rows of a build after the start loaded the imported profile: the person's chat, then Saved Messages. */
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

    /** The rows of a build with no chat in the database: Saved Messages only. */
    private static List<AirModel.Entry> savedOnly()
    {
        return new ArrayList<>(Collections.singletonList(entry(AirRepository.SAVED_ID, AirModel.EntryKind.SAVED)));
    }

    private static AirModel.Entry entry(final String id, final AirModel.EntryKind kind)
    {
        return new AirModel.Entry(id, kind, "Row " + id, AirModel.Reach.DIRECT, "", AirModel.PreviewStyle.MESSAGE, null,
                                  "", 0L, 0, 0, false, null, AirModel.Tone.index(id));
    }

    /** The person pinned first, then the group: the group stands first. */
    private static List<String> both()
    {
        return Arrays.asList(ChatFavoritesHelper.groupKey(STUDY), ChatFavoritesHelper.friendKey(PERSON));
    }

    /**
     * The process ends: what it read of the preferences goes with it, and the next start reads them from their files
     * (as Robolectric starts each test).
     */
    private static void processEnds() throws ClassNotFoundException
    {
        ReflectionHelpers.setStaticField(Class.forName("android.app.ContextImpl"), "sSharedPrefsCache", null);
    }

    @Test
    public void a_build_while_an_import_holds_the_chats_keeps_every_chat_pin()
    {
        assertEquals(ChatPins.Toggle.PINNED, ChatPins.toggle(chats, ChatFavoritesHelper.friendKey(PERSON)));
        assertEquals(ChatPins.Toggle.PINNED, ChatPins.toggle(chats, ChatFavoritesHelper.groupKey(STUDY)));
        // The import marked the chats and wiped their tables: the build reads all its lists and finds none of them.
        assertTrue(ImportHold.begin(context));
        final List<AirModel.Entry> none = savedOnly();
        AirRepository.pinEntries(context, none, new HashMap<>(), true);
        assertEquals("not known to be gone: every pin stays", both(), ChatPins.pinned(chats));
        assertEquals(AirModel.Entry.PIN_SAVED, none.get(0).pinRank);

        // The start loaded the chats of the imported profile, the person's only: the next build takes the group's pin.
        ImportHold.chatsLoaded(context);
        final Map<String, AirRepository.Source> sources = new HashMap<>();
        final List<AirModel.Entry> entries = rows(sources);
        AirRepository.pinEntries(context, entries, sources, true);
        assertEquals(Collections.singletonList(ChatFavoritesHelper.friendKey(PERSON)), ChatPins.pinned(chats));
        assertEquals(1, entries.get(0).pinRank);
    }

    @Test
    public void a_start_after_the_process_ended_reads_the_mark_from_its_file_and_keeps_the_pins_until_the_chats_load()
            throws Exception
    {
        // The pins in their file; the import marked the chats and wiped their tables, and the process ended
        // (System.exit) before a start loaded them.
        assertTrue(chats.edit().putString(ChatPins.PINNED, ChatFavoritesHelper.groupKey(STUDY) + "\n"
                                                           + ChatFavoritesHelper.friendKey(PERSON)).commit());
        assertTrue(ImportHold.begin(context));
        processEnds();

        // The next start reads the files, and builds the list before it has loaded the chats.
        chats = ChatPins.prefs(context);
        assertEquals(both(), ChatPins.pinned(chats));
        assertTrue("the mark, as the ended process left it", ImportHold.holds(context));
        AirRepository.pinEntries(context, savedOnly(), new HashMap<>(), true);
        assertEquals("every pin stays", both(), ChatPins.pinned(chats));

        ImportHold.chatsLoaded(context);
        final Map<String, AirRepository.Source> sources = new HashMap<>();
        AirRepository.pinEntries(context, rows(sources), sources, true);
        assertEquals(Collections.singletonList(ChatFavoritesHelper.friendKey(PERSON)), ChatPins.pinned(chats));
    }

    @Test
    public void a_start_that_loaded_no_chat_takes_the_mark_away_and_the_next_build_the_pins()
    {
        assertEquals(ChatPins.Toggle.PINNED, ChatPins.toggle(chats, ChatFavoritesHelper.friendKey(PERSON)));
        assertTrue(ImportHold.begin(context));
        // The imported profile has no chat: the start loaded none, and the mark goes all the same.
        ImportHold.chatsLoaded(context);
        assertFalse(ImportHold.holds(context));
        AirRepository.pinEntries(context, savedOnly(), new HashMap<>(), true);
        assertEquals(Collections.emptyList(), ChatPins.pinned(chats));
    }
}
