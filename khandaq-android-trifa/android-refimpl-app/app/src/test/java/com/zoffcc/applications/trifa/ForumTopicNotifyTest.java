package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.database.sqlite.SQLiteDatabase;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.StatusBarNotification;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rules 61 to 65): the notification of each place of a group with
 * topics, on Android. A message notifies under the key of its place: a topic's, the group's id and the topic's joined;
 * General's, the group's id, as the group's of before; the chat of a topic's key is its group. The title says the
 * group, then the place as rule 34 shows it: a topic's title or Unnamed topic, General's word in a group known to have
 * topics, the group alone without them. The band says the same and opens the place. A tap opens the place over the
 * list of the topics, the feed with Show as messages on; a topic's key in a group with no topics known opens its group
 * as before. Opening a place takes its own notification away, the feed the notification of every place of the group.
 * Our own event wakes nobody; a text of a topic does. What is new is reached by reflection, so that these were written,
 * and ran red, before it was there.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ForumTopicNotifyTest
{
    private static final String GROUP = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff";
    private static final String OTHER = "ffeeddccbbaa99887766554433221100ffeeddccbbaa99887766554433221100";
    private static final String FRIEND = "A0B1C2D3E4F5A0B1C2D3E4F5A0B1C2D3E4F5A0B1C2D3E4F5A0B1C2D3E4F5A0B1";
    private static final String LESSONS = "91afa260d5159acd";
    private static final String QUESTIONS = "71ff5caae09d3612";
    private static final String HALAQA = "Halaqa";
    private static final long NOW_S = 1_798_106_400L;
    private static final String NOTIFY = "com.zoffcc.applications.trifa.ForumTopicNotify";

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private Connection savedConnection;
    private OrmaDatabase savedOrma;
    private Context context;
    private Context contextBefore;
    private Handler handlerBefore;
    private int levelBefore;
    private NotificationManager nm;

    @Before
    public void setUp()
    {
        // The app's strings, as a phone in English shows them (unit tests have no resources of the app).
        context = new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication());
        savedConnection = OrmaDatabase.sqldb;
        savedOrma = TrifaToxService.orma;
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> {
        });
        TrifaToxService.orma = new OrmaDatabase("", "", false);
        AppSchemaForTest.create(db, AppSchemaForTest.version());
        db.execSQL(ForumTopicBook.SCHEMA_SQL);
        ForumTopicPlaces.everythingGone();
        ForumTopicScreens.heldChanged(null);
        contextBefore = MainActivity.context_s;
        handlerBefore = MainActivity.main_handler_s;
        MainActivity.context_s = context;
        MainActivity.main_handler_s = new Handler(Looper.getMainLooper());
        levelBefore = MainActivity.PREF__notification_level;
        MainActivity.PREF__notification_level = NotifyLevel.NORMAL;
        nm = RuntimeEnvironment.getApplication().getSystemService(NotificationManager.class);
        HelperMsgNotification.global_active_notifications.clear();
        // No contact has any of these keys: the friend lookup answers from its cache, without toxcore.
        for (final String key : new String[]{GROUP, OTHER, GROUP + "#" + LESSONS, OTHER + "#" + LESSONS})
        {
            MainActivity.cache_pubkey_fnum.put(key, -1L);
        }
    }

    @After
    public void tearDown()
    {
        HelperMsgNotification.global_active_notifications.clear();
        MainActivity.cache_pubkey_fnum.clear();
        MainActivity.PREF__notification_level = levelBefore;
        MainActivity.context_s = contextBefore;
        MainActivity.main_handler_s = handlerBefore;
        ForumTopicScreens.setShowsAsMessages(context, GROUP, false);
        ForumTopicPlaces.everythingGone();
        ForumTopicScreens.heldChanged(null);
        OrmaDatabase.sqldb = savedConnection;
        TrifaToxService.orma = savedOrma;
        db.close();
    }

    /**
     * Rule 61: a message notifies under the key of the place it stands in: a topic's, the group's id and the topic's
     * joined; General's and a private message's, the group's id. The chat of a topic's key is its group; any other key
     * is a chat of its own, a contact's or a group's, and so is a key whose end is no topic.
     */
    @Test
    public void a_message_notifies_under_the_key_of_its_place_whose_chat_is_its_group()
    {
        final String lessons = GROUP + "#" + LESSONS;
        assertEquals(lessons, ForumTopicPlace.chatIdOfRow(row(LESSONS, 0)));
        assertEquals(GROUP, ForumTopicPlace.chatIdOfRow(row(null, 0)));
        assertEquals("a private message stands in no topic", GROUP, ForumTopicPlace.chatIdOfRow(row(null, 1)));

        assertEquals(GROUP, chatOf(lessons));
        assertEquals(LESSONS, topicOf(lessons));
        assertEquals(GROUP, chatOf(GROUP));
        assertNull(topicOf(GROUP));
        assertEquals(FRIEND, chatOf(FRIEND));
        assertNull(topicOf(FRIEND));
        assertEquals(GROUP + "#zz", chatOf(GROUP + "#zz"));
        assertNull(topicOf(GROUP + "#zz"));
        assertNull(topicOf(GROUP + "#0000000000000000"));
        assertNull(chatOf(null));
        assertNull(topicOf(null));
    }

    /**
     * Rule 63: the title names the group, then the place as rule 34 shows it, each isolated: a topic's title, Unnamed
     * topic for one not held; General's word for the group's key in a group known to have topics; nothing more for a
     * group without topics, a contact or no title.
     */
    @Test
    public void the_title_names_the_group_then_the_place()
    {
        ForumTopicBook.offer(GROUP, LESSONS, topic("", "Lessons", false));
        ForumTopicPlaces.groupHasTopics(GROUP);

        assertEquals("Lessons", placeTitle(GROUP + "#" + LESSONS));
        assertEquals("Unnamed topic", placeTitle(GROUP + "#" + QUESTIONS));
        assertEquals("General", placeTitle(GROUP));
        assertNull("no topics here", placeTitle(OTHER));
        assertNull(placeTitle(FRIEND));

        assertEquals(NameRules.isolate(HALAQA) + " \u203A " + NameRules.isolate("Lessons"), titled(HALAQA, "Lessons"));
        assertEquals(HALAQA, titled(HALAQA, null));
        assertEquals(HALAQA, titled(HALAQA, ""));
        assertNull(titled(null, "Lessons"));
    }

    /**
     * Rules 63 and 64: the band of a place is its group's, its tile and its tone, titled with the place after the
     * group, and opens the place; General's in a group with topics says General; a group without topics as before. At
     * No sender name it names neither the group nor the place, and still opens the place.
     */
    @Test
    public void the_band_of_a_place_says_the_group_then_the_place_and_opens_it()
    {
        group(GROUP, HALAQA);
        group(OTHER, "Circle");
        ForumTopicBook.offer(GROUP, LESSONS, topic("", "Lessons", false));
        ForumTopicPlaces.groupHasTopics(GROUP);
        final String lessons = GROUP + "#" + LESSONS;

        final AirBand.Content topic = AirBand.forMessage(context, lessons, HALAQA, "hello", null, null);
        assertEquals(NameRules.isolate(HALAQA) + " \u203A " + NameRules.isolate("Lessons"), topic.title);
        assertEquals(AirBand.Content.Opens.GROUP, topic.opens);
        assertEquals(lessons, topic.chatKey);
        assertEquals(HALAQA, topic.tileTitle);
        assertEquals(AirModel.Tone.index(GROUP), topic.tone);
        assertEquals("hello", topic.body);

        final AirBand.Content general = AirBand.forMessage(context, GROUP, HALAQA, "hello", null, null);
        assertEquals(NameRules.isolate(HALAQA) + " \u203A " + NameRules.isolate("General"), general.title);
        assertEquals(GROUP, general.chatKey);

        final AirBand.Content before = AirBand.forMessage(context, OTHER, "Circle", "hello", null, null);
        assertEquals("Circle", before.title);
        assertEquals(OTHER, before.chatKey);

        MainActivity.PREF__notification_level = NotifyLevel.NO_SENDER;
        final AirBand.Content nameless = AirBand.forMessage(context, lessons, HALAQA, "hello", null, null);
        assertEquals(context.getString(org.khandaq.messenger.R.string.notification_app_title), nameless.title);
        assertEquals(AirBand.Content.Opens.GROUP, nameless.opens);
        assertEquals(lessons, nameless.chatKey);
    }

    /**
     * Rule 64: a tap on the notification of a topic opens the topic over the list of the topics; General's opens
     * General over it; with Show as messages on, the feed alone. A topic's key in a group this device knows no topics
     * of opens its group as before.
     */
    @Test
    public void a_tap_opens_the_place_over_the_list_of_the_topics()
    {
        group(GROUP, HALAQA);
        group(OTHER, "Circle");
        ForumTopicPlaces.groupHasTopics(GROUP);
        final Activity from = Robolectric.buildActivity(Activity.class).create().get();
        drainStarted(from);

        HelperMsgNotification.open_chat_from_notification_key(from, GROUP + "#" + LESSONS);
        assertEquals(Arrays.asList("list " + GROUP, "place " + GROUP + " " + LESSONS), started(from));

        HelperMsgNotification.open_chat_from_notification_key(from, GROUP);
        assertEquals(Arrays.asList("list " + GROUP, "place " + GROUP + " " + ForumTopicRules.GENERAL), started(from));

        ForumTopicScreens.setShowsAsMessages(from, GROUP, true);
        HelperMsgNotification.open_chat_from_notification_key(from, GROUP + "#" + LESSONS);
        assertEquals(Collections.singletonList("place " + GROUP + " " + ForumTopicPlace.FEED_VALUE), started(from));

        HelperMsgNotification.open_chat_from_notification_key(from, OTHER + "#" + LESSONS);
        assertEquals(Collections.singletonList("place " + OTHER + " null"), started(from));
    }

    /**
     * Rule 65: opening General or a topic takes its own notification away, and no other; the feed, and the group as
     * before, take away the notification of every place of the group, whoever posted it. Those of another group stay.
     */
    @Test
    public void opening_a_place_takes_its_own_notification_away_and_the_feed_every_place()
    {
        final String lessons = GROUP + "#" + LESSONS;
        final String questions = GROUP + "#" + QUESTIONS;
        final String elsewhere = OTHER + "#" + LESSONS;
        for (final String key : new String[]{GROUP, lessons, questions, OTHER, elsewhere})
        {
            post(key);
        }
        // This process told of the other group's: taking the group's away leaves it some.
        HelperMsgNotification.note_chat_notification_shown(OTHER);
        HelperMsgNotification.note_chat_notification_shown(elsewhere);

        removePlace(GROUP, ForumTopicPlace.ofTopic(LESSONS));
        assertEquals(tags(GROUP, questions, OTHER, elsewhere), posted());

        removePlace(GROUP, ForumTopicPlace.GENERAL);
        assertEquals(tags(questions, OTHER, elsewhere), posted());

        post(GROUP);
        post(lessons);
        removePlace(GROUP, ForumTopicPlace.FEED);
        assertEquals(tags(OTHER, elsewhere), posted());

        post(GROUP);
        post(questions);
        removePlace(GROUP, ForumTopicPlace.GROUP);
        assertEquals(tags(OTHER, elsewhere), posted());
    }

    /**
     * Rule 62, the sender: our own event of the topics wakes nobody by push, whatever its op; a text of a topic, a text
     * of none and one that only looks like an event wake as before.
     */
    @Test
    public void our_own_event_wakes_nobody_and_a_text_of_a_topic_does()
    {
        for (final String op : new String[]{ForumTopicRules.OP_NEW, ForumTopicRules.OP_EDIT})
        {
            final String event = ForumTopicRules.writeEvent(LESSONS, op, NOW_S, "", "Lessons", "Topic: %1",
                                                            "Unnamed topic", null);
            assertNotNull(ForumTopicRules.readEvent(event).event);
            assertFalse(op, wakesForText(event));
        }
        for (final String op : new String[]{ForumTopicRules.OP_CLOSE, ForumTopicRules.OP_OPEN})
        {
            final String event = ForumTopicRules.writeEvent(LESSONS, op, NOW_S, "", null, "Topic %1",
                                                            "Unnamed topic", "Lessons");
            assertFalse(op, wakesForText(event));
        }
        assertTrue(wakesForText("[KQ|t|" + LESSONS + "]\nSalam"));
        assertTrue(wakesForText("Salam"));
        assertTrue(wakesForText(ForumTopicRules.EVENT_PREFIX + "zz]\nSalam"));
        assertTrue(wakesForText(""));
    }

    // ---- helpers ----

    private static GroupMessage row(final String topic, final int privateMessage)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = GROUP;
        m.forum_topic = topic;
        m.private_message = privateMessage;
        return m;
    }

    private static ForumTopicListRules.Topic topic(final String icon, final String title, final boolean closed)
    {
        final byte[] opener = new byte[32];
        Arrays.fill(opener, (byte) 0x22);
        return new ForumTopicListRules.Topic(NOW_S, opener, NOW_S, icon.getBytes(StandardCharsets.UTF_8),
                                             title.getBytes(StandardCharsets.UTF_8), NOW_S, closed);
    }

    private static void group(final String id, final String name)
    {
        final GroupDB g = new GroupDB();
        g.group_identifier = id;
        g.who_invited__tox_public_key_string = "";
        g.name = name;
        TrifaToxService.orma.insertIntoGroupDB(g);
    }

    /** A notification of the chat key, as the app posts one: under the tag of the key and its one id. */
    private void post(final String key)
    {
        final Notification n = new Notification.Builder(context, "test")
                .setSmallIcon(android.R.drawable.stat_notify_chat).setContentTitle(key).build();
        nm.notify(HelperMsgNotification.msg_notification_tag(key), HelperMsgNotification.MSG_NOTIFICATION_ID, n);
    }

    private static List<String> tags(final String... keys)
    {
        final List<String> out = new ArrayList<>();
        for (final String key : keys)
        {
            out.add(HelperMsgNotification.msg_notification_tag(key));
        }
        Collections.sort(out);
        return out;
    }

    /** The tags of the message notifications up now, once what the main thread was asked to do is done. */
    private List<String> posted()
    {
        shadowOf(Looper.getMainLooper()).idle();
        final List<String> out = new ArrayList<>();
        for (final StatusBarNotification n : nm.getActiveNotifications())
        {
            if (n.getId() == HelperMsgNotification.MSG_NOTIFICATION_ID)
            {
                out.add(n.getTag());
            }
        }
        Collections.sort(out);
        return out;
    }

    /** What the activities started since the last look were: "list GROUP", or "place GROUP PLACE". */
    private static List<String> started(final Activity from)
    {
        final List<String> out = new ArrayList<>();
        for (Intent i = shadowOf(from).getNextStartedActivity(); i != null; i = shadowOf(from).getNextStartedActivity())
        {
            final String screen = i.getComponent() == null ? "" : i.getComponent().getClassName();
            if (screen.equals(ForumTopicListActivity.class.getName()))
            {
                out.add("list " + i.getStringExtra(ForumTopicListActivity.EXTRA_GROUP));
            }
            else if (screen.equals(GroupMessageListActivity.class.getName()))
            {
                out.add("place " + i.getStringExtra("group_id") + " " + i.getStringExtra(ForumTopicPlace.EXTRA));
            }
            else
            {
                out.add("other " + screen);
            }
        }
        // The newest comes first (ShadowInstrumentation.getNextStartedActivity): in the order they were started.
        Collections.reverse(out);
        return out;
    }

    private static void drainStarted(final Activity from)
    {
        started(from);
    }

    private String chatOf(final String key)
    {
        return (String) call(NOTIFY, "chatOf", new Class<?>[]{String.class}, key);
    }

    private String topicOf(final String key)
    {
        return (String) call(NOTIFY, "topicOf", new Class<?>[]{String.class}, key);
    }

    private String placeTitle(final String key)
    {
        return (String) call(NOTIFY, "placeTitle", new Class<?>[]{Context.class, String.class}, context, key);
    }

    private static String titled(final String chat, final String place)
    {
        return (String) call(NOTIFY, "titled", new Class<?>[]{String.class, String.class}, chat, place);
    }

    private static void removePlace(final String groupId, final ForumTopicPlace place)
    {
        call(HelperMsgNotification.class.getName(), "remove_place_notification",
             new Class<?>[]{String.class, ForumTopicPlace.class}, groupId, place);
    }

    private static boolean wakesForText(final String text)
    {
        return (Boolean) call(PushPreviewSender.class.getName(), "wakesForText", new Class<?>[]{String.class}, text);
    }

    private static Object call(final String type, final String name, final Class<?>[] types, final Object... args)
    {
        try
        {
            final Method method = Class.forName(type).getDeclaredMethod(name, types);
            method.setAccessible(true);
            return method.invoke(null, args);
        }
        catch (InvocationTargetException e)
        {
            final Throwable cause = e.getCause();
            if (cause instanceof RuntimeException)
            {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error)
            {
                throw (Error) cause;
            }
            throw new IllegalStateException(cause);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError("no " + type.substring(type.lastIndexOf('.') + 1) + "." + name
                                     + " (docs/DESIGN-group-topics.md 12.15): " + e, e);
        }
    }
}
