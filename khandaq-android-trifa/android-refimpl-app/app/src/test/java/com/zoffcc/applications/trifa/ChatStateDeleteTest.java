package com.zoffcc.applications.trifa;

import android.app.Application;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, H1b): Delete profile and Erase everything take what the profile left of its chats
 * outside its database, as a set aside takes it with the profile: the pins of its chats and of its messages, the state
 * of its chats in each file of that state (the stars, the places the chats were left, the topics shown as messages,
 * the circles played, what its groups show a new member, their hidden lists and their moderation), and the mark of an
 * import whose chats no start loaded yet. The notification channels of its chats, which carry their names, go too;
 * the channels of the app stay.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ChatStateDeleteTest
{
    /** The folders of the app are those of the test (DeleteGuard). */
    @Rule
    public final OwnFolders own = new OwnFolders();

    private static final String PERSON = "A1".repeat(32);
    private static final String STUDY = "5717d1".repeat(10) + "5717";
    private static final long AT = 1_765_500_000_000L;

    /** The files of the pins and of the state of the chats, as their stores name them. */
    private static final String[] FILES = {ChatPins.PREFS_NAME, MessagePins.PREFS_NAME, "khandaq_circles_seen",
                                           NewMemberHistoryStore.PREFS_NAME, GroupHiddenList.PREFS_NAME,
                                           GroupModeration.PREFS_NAME};

    private Context context;
    private SharedPreferences prefs;
    private NotificationManager nm;

    @Before
    public void setUp()
    {
        context = ApplicationProvider.getApplicationContext();
        prefs = PreferenceManager.getDefaultSharedPreferences(context);
        prefs.edit().clear().commit();
        clearStores();
        nm = context.getSystemService(NotificationManager.class);
        AppLockHelper.vaultOn = AppLockHelper.LOCK_VAULT;
    }

    @After
    public void tearDown()
    {
        prefs.edit().clear().commit();
        clearStores();
        AppLockHelper.vaultOn = AppLockHelper.LOCK_VAULT;
    }

    private SharedPreferences store(final String file)
    {
        return context.getSharedPreferences(file, Context.MODE_PRIVATE);
    }

    private void clearStores()
    {
        for (final String file : FILES)
        {
            store(file).edit().clear().commit();
        }
    }

    /**
     * What the person left of the chats of the profile: a chat pinned, Saved Messages unpinned, a message pinned, a
     * star, the place a chat was left, the topics of a group shown as messages, a circle played, what the group shows a
     * new member, its hidden list and its moderation; then an import over the profile marked its chats.
     */
    private void leave()
    {
        final SharedPreferences chats = ChatPins.prefs(context);
        assertEquals(ChatPins.Toggle.PINNED, ChatPins.toggle(chats, ChatFavoritesHelper.friendKey(PERSON)));
        ChatPins.setSavedPinned(chats, false);
        assertTrue(ChatFavoritesHelper.toggleFavoriteKey(context, ChatFavoritesHelper.groupKey(STUDY)));
        final SharedPreferences messages = MessagePins.prefs(context);
        MessagePins.pin(messages, MessagePins.directKey(PERSON), 41L);
        messages.edit().putString(ChatResumeStore.placeKey(MessagePins.directKey(PERSON)), "41," + AT + ",12")
                .commit();
        ForumTopicScreens.setShowsAsMessages(context, STUDY, true);
        CircleRows.markPlayed(context, true, 7L);
        final SharedPreferences history = NewMemberHistoryStore.prefs(context);
        NewMemberHistoryStore.choose(history, STUDY, true);
        NewMemberHistoryStore.joined(history, STUDY, AT, true);
        NewMemberHistoryStore.served(history, STUDY, PERSON, AT);
        NewMemberHistoryStore.markPreview(history, STUDY, "5e1f", true);
        store(GroupHiddenList.PREFS_NAME).edit().putLong("at:" + STUDY, AT).putBoolean("hidden:" + STUDY, true)
                                         .commit();
        store(GroupModeration.PREFS_NAME).edit().putString("entries:" + STUDY, "AAEC")
                                         .putString("line:" + STUDY, "line").commit();
        assertTrue(ImportHold.begin(context));
        for (final String file : FILES)
        {
            assertFalse(file, store(file).getAll().isEmpty());
        }
    }

    /** What the stores of the pins and of the state of the chats hold, file by file. */
    private List<String> left()
    {
        final List<String> keys = new ArrayList<>();
        for (final String file : FILES)
        {
            for (final String key : store(file).getAll().keySet())
            {
                keys.add(file + " " + key);
            }
        }
        Collections.sort(keys);
        return keys;
    }

    /** The channels of a person's chat and of a group's with a sound of their own, named after them (SoundChannels). */
    private List<String> chatChannels()
    {
        final List<String> ids = new ArrayList<>();
        for (final String chat : new String[]{PERSON, STUDY})
        {
            for (final SoundPolicy.Variant variant : SoundPolicy.Variant.values())
            {
                final String id = SoundChannels.chatId(SoundChannels.chatPart(chat), SoundSet.WOOD, variant, 7L);
                assertNotNull(SoundChannels.parseChat(id));
                nm.createNotificationChannel(new NotificationChannel(id, "Chat " + chat.substring(0, 4),
                                                                     NotificationManager.IMPORTANCE_HIGH));
                ids.add(id);
            }
        }
        return ids;
    }

    /** Channels of the app: of messages and of requests in a set, and one of the first version. */
    private List<String> appChannels()
    {
        final List<String> ids = Arrays.asList(
                SoundChannels.id(SoundChannels.Kind.MESSAGES, SoundSet.WOOD, SoundPolicy.Variant.VIBRATE, 7L),
                SoundChannels.id(SoundChannels.Kind.REQUESTS, SoundSet.WOOD, SoundPolicy.Variant.STILL, 7L),
                HelperMsgNotification.CHANNEL_ID_MSG_SOUND_AND_VIBRATE);
        for (final String id : ids)
        {
            assertNull(SoundChannels.parseChat(id));
            nm.createNotificationChannel(new NotificationChannel(id, id, NotificationManager.IMPORTANCE_DEFAULT));
        }
        return ids;
    }

    @Test
    public void delete_profile_takes_the_pins_the_state_of_the_chats_and_the_mark_of_an_import()
    {
        leave();
        DbSecretKeyStorage.wipeUserProfile(context);
        assertEquals("nothing of its chats is left for the next profile", Collections.emptyList(), left());
        assertFalse(ImportHold.holds(context));
        assertFalse(prefs.contains(ImportHold.PREF));
    }

    @Test
    public void delete_profile_takes_the_channels_of_its_chats_and_leaves_those_of_the_app()
    {
        final List<String> chats = chatChannels();
        final List<String> app = appChannels();
        DbSecretKeyStorage.wipeUserProfile(context);
        for (final String id : chats)
        {
            assertNull("named after a chat of the deleted profile: " + id, nm.getNotificationChannel(id));
        }
        for (final String id : app)
        {
            assertNotNull(id, nm.getNotificationChannel(id));
        }
    }

    @Test
    public void erase_everything_takes_them_too()
    {
        leave();
        final List<String> chats = chatChannels();
        final List<String> app = appChannels();
        assertTrue(AppLockHelper.beginErase(context));
        AppLockHelper.finishErase(context);
        assertEquals(Collections.emptyList(), left());
        assertFalse(ImportHold.holds(context));
        for (final String id : chats)
        {
            assertNull(id, nm.getNotificationChannel(id));
        }
        for (final String id : app)
        {
            assertNotNull(id, nm.getNotificationChannel(id));
        }
    }
}
