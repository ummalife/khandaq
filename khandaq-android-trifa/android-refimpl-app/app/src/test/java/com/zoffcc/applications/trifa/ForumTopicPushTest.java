package com.zoffcc.applications.trifa;

import android.app.Application;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.database.sqlite.SQLiteDatabase;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.StatusBarNotification;

import androidx.preference.PreferenceManager;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static com.zoffcc.applications.trifa.TRIFAGlobals.NOTIFICATION_EDIT_ACTION.NOTIFICATION_EDIT_ACTION_EMPTY_THE_LIST;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rule 68): the push preview of a group with topics, through the
 * receiver as it is (PushPreviewReceiver.present, reached by reflection: what it answers says why nothing was posted),
 * each preview sealed as a sender seals it. A preview of a topic (tid) is posted in the notification of its place,
 * under the place's key: its tag, its tap and its marks. Its title says the group, then the topic as this device holds
 * it, else as the preview carries it (tt), else Unnamed topic; one without tid is General's, titled General in a group
 * this device knows to have topics, the group alone in one it does not. The mute of a topic holds back a preview of the
 * topic, a mention too; the group's mute every preview of the group; the group on screen a preview of every place of
 * it. A topic's preview sounds and posts on its group's own sound and channel. The database is the SQLite of Android:
 * open, as in the app while it runs; none, as in a process the push started. The receiver's cases of the vectors
 * (tools/topics/topic_vectors.json, "push") take the same path.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ForumTopicPushTest
{
    private static final String SENDER = "A0B1C2D3E4F5A0B1C2D3E4F5A0B1C2D3E4F5A0B1C2D3E4F5A0B1C2D3E4F5A0B1";
    private static final String MEMBER = "B6C7D8E9F0A1B6C7D8E9F0A1B6C7D8E9F0A1B6C7D8E9F0A1B6C7D8E9F0A1B6C7";
    private static final String GROUP = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff";
    private static final String OTHER = "ffeeddccbbaa99887766554433221100ffeeddccbbaa99887766554433221100";
    private static final String LESSONS = "91afa260d5159acd";
    private static final String QUESTIONS = "71ff5caae09d3612";
    private static final String CIRCLE = "Circle";
    private static final String STUDY = "Study";
    private static final long NOW_S = 1_798_106_400L;
    private static final String VECTORS = "../../../tools/topics/topic_vectors.json";
    /** Each preview tells of an event of its own: what was shown is remembered beyond a test. */
    private static final AtomicLong EVENTS = new AtomicLong(7_000L);

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();
    @Rule
    public final Screens screens = new Screens();

    private SQLiteDatabase db;
    private Connection savedConnection;
    private OrmaDatabase savedOrma;
    private Context contextBefore;
    private Handler handlerBefore;
    private GroupMessageListActivity screenBefore;
    private String screenGroupBefore;
    private Context context;
    private NotificationManager nm;

    @Before
    public void setUp()
    {
        context = new AppWords(RuntimeEnvironment.getApplication());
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
        screenBefore = MainActivity.group_message_list_activity;
        screenGroupBefore = GroupMessageListActivity.group_id;
        MainActivity.context_s = context;
        MainActivity.main_handler_s = new Handler(Looper.getMainLooper());
        MainActivity.group_message_list_activity = null;
        HelperMsgNotification.global_active_notifications.clear();
        nm = RuntimeEnvironment.getApplication().getSystemService(NotificationManager.class);
        assertNotNull(PushPreviewStore.masterKey(context));
        assertTrue(PushPreviewStore.allowSender(context, SENDER));
        // The receiver waits a quarter of a second for each name a running app has (PushPreviewReceiver.lookUp): each
        // kind of read is made once here, so that none of its reads is the first of its kind in this process.
        TrifaToxService.orma.selectFromFriendList().tox_public_key_stringEq(SENDER).toList();
        TrifaToxService.orma.selectFromGroupDB().group_identifierEq(GROUP).toList();
        ForumTopicBook.held(GROUP);
    }

    @After
    public void tearDown()
    {
        HelperMsgNotification.global_active_notifications.clear();
        MainActivity.context_s = contextBefore;
        MainActivity.main_handler_s = handlerBefore;
        MainActivity.group_message_list_activity = screenBefore;
        GroupMessageListActivity.group_id = screenGroupBefore;
        ForumTopicPlaces.everythingGone();
        ForumTopicScreens.heldChanged(null);
        OrmaDatabase.sqldb = savedConnection;
        TrifaToxService.orma = savedOrma;
        db.close();
    }

    /**
     * Rule 68: a preview of a topic is posted in the notification of the topic, under the key of its place, and its tap
     * opens the place. The title says the group, then the topic as this device holds it, before the title the preview
     * carries; the member who wrote leads the text, as in any group's.
     */
    @Test
    public void a_preview_of_a_topic_is_posted_in_the_notification_of_the_topic()
    {
        ForumTopicBook.offer(GROUP, LESSONS, topic("Lessons"));
        final String lessons = GROUP + "#" + LESSONS;

        assertEquals(PushPreviewReceiver.Outcome.SHOWN, wake(said("Salam", LESSONS, "Old title")));
        assertEquals(tags(lessons), posted());
        final Notification n = notification(lessons);
        assertEquals(titled(CIRCLE, "Lessons"), title(n));
        assertEquals(NameRules.isolate("Member") + ": Salam", body(n));
        assertEquals(lessons, opens(n));
        assertTrue(HelperMsgNotification.global_active_notifications.contains(lessons));
    }

    /**
     * Rules 40 and 68: a topic this device does not hold is titled as the preview carries it (tt), shown as rule 34
     * says, and Unnamed topic without one; so is every topic in a process the push started: with no database open it
     * holds none.
     */
    @Test
    public void a_topic_not_held_here_is_titled_as_the_preview_carries_it_else_unnamed_topic()
    {
        final String lessons = GROUP + "#" + LESSONS;
        assertEquals(PushPreviewReceiver.Outcome.SHOWN, wake(said("Salam", LESSONS, "  Lessons  ")));
        assertEquals(titled(CIRCLE, "Lessons"), title(notification(lessons)));
        assertEquals(PushPreviewReceiver.Outcome.SHOWN, wake(said("Salam", QUESTIONS, null)));
        assertEquals(titled(CIRCLE, "Unnamed topic"), title(notification(GROUP + "#" + QUESTIONS)));

        final Connection open = OrmaDatabase.sqldb;
        final OrmaDatabase orma = TrifaToxService.orma;
        TrifaToxService.orma = null;
        OrmaDatabase.sqldb = null;
        try
        {
            assertEquals(PushPreviewReceiver.Outcome.SHOWN, wake(said("Peace", LESSONS, "Lessons of the week")));
            assertEquals(titled(CIRCLE, "Lessons of the week"), title(notification(lessons)));
        }
        finally
        {
            OrmaDatabase.sqldb = open;
            TrifaToxService.orma = orma;
        }
        assertEquals(tags(lessons, GROUP + "#" + QUESTIONS), posted());
    }

    /**
     * Rule 68: a preview without a topic is General's, posted in the group's notification as before topics; titled
     * General after the group in a group this device knows to have topics, the group alone in one it does not.
     */
    @Test
    public void a_preview_without_a_topic_is_generals_titled_general_where_the_group_has_topics()
    {
        ForumTopicPlaces.groupHasTopics(GROUP);

        assertEquals(PushPreviewReceiver.Outcome.SHOWN, wake(said("Salam", null, null)));
        assertEquals(titled(CIRCLE, "General"), title(notification(GROUP)));
        assertEquals(GROUP, opens(notification(GROUP)));

        assertEquals(PushPreviewReceiver.Outcome.SHOWN, wake(saidIn(OTHER, STUDY, "Salam", null, null)));
        assertEquals(STUDY, title(notification(OTHER)));
        assertEquals(tags(GROUP, OTHER), posted());
    }

    /**
     * Rule 40 on the receiver's cases of the vectors, on the app's path from the preview to its title: the topic of tid
     * is the title this device holds for it (heldHere), else the one the preview carries (tt), else Unnamed topic; a
     * preview without tid is General's, the group alone in a group this device knows no topics of. Each case in a
     * group of its own.
     */
    @Test
    public void the_receiver_titles_a_topic_as_the_push_vectors_say() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        final JsonObject vectors = JsonParser.parseString(
                new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)).getAsJsonObject();
        int cases = 0;
        for (final JsonElement e : vectors.getAsJsonArray("push"))
        {
            final JsonObject c = e.getAsJsonObject();
            if (c.has("message"))
            {
                // A case of the sender (ForumTopicListVectorsTest).
                continue;
            }
            cases++;
            final String id = c.get("id").getAsString();
            final JsonObject fields = c.getAsJsonObject("fields");
            final String tid = stringOrNull(fields, "tid");
            final String held = stringOrNull(c, "heldHere");
            final String expected = stringOrNull(c.getAsJsonObject("expect"), "topicTitle");
            final String group = GROUP.substring(0, 62) + String.format(Locale.ROOT, "%02x", cases);
            if (held != null)
            {
                ForumTopicBook.offer(group, tid, topic(held));
            }
            assertEquals(id, PushPreviewReceiver.Outcome.SHOWN,
                         wake(saidIn(group, CIRCLE, "Salam", tid, stringOrNull(fields, "tt"))));
            final String place = (tid == null) ? group : group + "#" + tid;
            assertEquals(id, (expected == null) ? CIRCLE : titled(CIRCLE, expected), title(notification(place)));
        }
        assertTrue("the receiver's cases", cases > 0);
    }

    /**
     * Rules 67 and 68: the mute of a topic holds back a preview of the topic, one that mentions us too: the mention
     * gets through when its message comes. A preview of another topic and one of General are posted; a mute that ended
     * holds back nothing.
     */
    @Test
    public void the_mute_of_a_topic_holds_back_a_preview_of_the_topic_a_mention_too()
    {
        mutes(GROUP + "#" + LESSONS, ChatMute.FOREVER);

        assertEquals(PushPreviewReceiver.Outcome.MUTED, wake(said("Salam", LESSONS, "Lessons")));
        assertEquals(PushPreviewReceiver.Outcome.MUTED, wake(mentioning(said("Salam", LESSONS, "Lessons"))));
        assertEquals(Collections.emptyList(), posted());
        assertEquals(PushPreviewReceiver.Outcome.SHOWN, wake(said("Salam", QUESTIONS, "Questions")));
        assertEquals(PushPreviewReceiver.Outcome.SHOWN, wake(said("Salam", null, null)));
        assertEquals(tags(GROUP, GROUP + "#" + QUESTIONS), posted());

        mutes(GROUP + "#" + LESSONS, ChatMute.nowSec() - 60L);
        assertEquals(PushPreviewReceiver.Outcome.SHOWN, wake(said("Salam", LESSONS, "Lessons")));
    }

    /** Rule 68: the group's mute holds back every preview of the group, a topic's and General's, as before. */
    @Test
    public void the_mute_of_the_group_holds_back_every_preview_of_it()
    {
        mutes(GROUP, ChatMute.FOREVER);

        assertEquals(PushPreviewReceiver.Outcome.MUTED, wake(said("Salam", LESSONS, "Lessons")));
        assertEquals(PushPreviewReceiver.Outcome.MUTED, wake(said("Salam", null, null)));
        assertEquals(Collections.emptyList(), posted());
    }

    /**
     * Rules 63 and 68: at No text the title names the group and the topic, and the text says only what came; at No
     * sender name it names neither and says the words under "Khandaq". A preview that names no member is titled as any;
     * one that came too late says only that a message came, under "Khandaq". Each in the notification of the topic.
     */
    @Test
    public void the_levels_name_the_topic_where_they_name_the_group()
    {
        final String lessons = GROUP + "#" + LESSONS;
        final PushPreviewText.Labels labels = PushPreviewReceiver.labels(context);

        level(NotifyLevel.NO_TEXT);
        assertEquals(PushPreviewReceiver.Outcome.SHOWN, wake(said("Salam", LESSONS, "Lessons")));
        assertEquals(tags(lessons), posted());
        assertEquals(titled(CIRCLE, "Lessons"), title(notification(lessons)));
        assertEquals(labels.newMessage(), body(notification(lessons)));

        level(NotifyLevel.NO_SENDER);
        assertEquals(PushPreviewReceiver.Outcome.SHOWN, wake(said("Salam", LESSONS, "Lessons")));
        assertEquals(labels.appTitle(), title(notification(lessons)));
        assertEquals("Salam", body(notification(lessons)));

        level(NotifyLevel.NORMAL);
        assertEquals(PushPreviewReceiver.Outcome.SHOWN, wake(nameless("Salam", LESSONS, "Lessons")));
        assertEquals(titled(CIRCLE, "Lessons"), title(notification(lessons)));
        assertEquals("Salam", body(notification(lessons)));

        assertEquals(PushPreviewReceiver.Outcome.SHOWN, wake(late(said("Salam", LESSONS, "Lessons"))));
        assertEquals(labels.appTitle(), title(notification(lessons)));
        assertEquals(labels.newMessage(), body(notification(lessons)));
        assertEquals(tags(lessons), posted());
    }

    /**
     * Rule 68 with the marks of previews (docs/PUSH_PREVIEWS.md, "Recipient"): a preview again of a text the
     * notification of its topic already shows adds nothing, since that notification is where its marks are read.
     */
    @Test
    public void a_preview_the_notification_of_its_topic_already_shows_adds_nothing()
    {
        assertEquals(PushPreviewReceiver.Outcome.SHOWN, wake(waiting("Salam once", LESSONS)));
        assertEquals(PushPreviewReceiver.Outcome.ALREADY_SHOWN, wake(waiting("Salam once", LESSONS)));
        assertEquals(tags(GROUP + "#" + LESSONS), posted());
    }

    /** Rules 65 and 68: while the group is on screen, a preview of every place of it is held back, a topic's too. */
    @Test
    public void the_group_on_screen_holds_back_a_preview_of_every_place_of_it()
    {
        MainActivity.group_message_list_activity = screens.build(GroupMessageListActivity.class).get();
        GroupMessageListActivity.group_id = GROUP;

        assertEquals(PushPreviewReceiver.Outcome.CHAT_OPEN, wake(said("Salam", LESSONS, "Lessons")));
        assertEquals(PushPreviewReceiver.Outcome.CHAT_OPEN, wake(said("Salam", null, null)));
        assertEquals(PushPreviewReceiver.Outcome.SHOWN, wake(saidIn(OTHER, STUDY, "Salam", null, null)));
        assertEquals(tags(OTHER), posted());
    }

    /**
     * Rules 61 and 68: a preview of a topic sounds and posts as one of its group: by the group's own sound as the app
     * copied it, No sound on the silent channel, a set of its own on the group's channel, named after the group.
     */
    @Test
    public void a_preview_of_a_topic_takes_the_groups_own_sound_and_channel()
    {
        sounds(GROUP, ChatSound.NONE);
        assertEquals(PushPreviewReceiver.Outcome.SHOWN, wake(said("Salam", LESSONS, "Lessons")));
        assertEquals(MainActivity.channelId_newmessage_silent, only().getChannelId());

        sounds(GROUP, SoundSet.WOOD);
        assertEquals(PushPreviewReceiver.Outcome.SHOWN, wake(said("Salam", LESSONS, "Lessons")));
        final NotificationChannel channel = nm.getNotificationChannel(only().getChannelId());
        assertNotNull(channel);
        assertEquals(CIRCLE, String.valueOf(channel.getName()));
    }

    /**
     * Rules 65 and 68: opening General takes away General's notification and leaves the topic's that the push posted;
     * opening the topic takes that one away.
     */
    @Test
    public void opening_a_place_takes_away_the_notification_the_push_posted_there_and_no_other()
    {
        final String lessons = GROUP + "#" + LESSONS;
        assertEquals(PushPreviewReceiver.Outcome.SHOWN, wake(said("Salam", LESSONS, "Lessons")));
        assertEquals(PushPreviewReceiver.Outcome.SHOWN, wake(said("Salam", null, null)));
        assertEquals(tags(GROUP, lessons), posted());

        HelperMsgNotification.remove_place_notification(GROUP, ForumTopicPlace.GENERAL);
        assertEquals(tags(lessons), posted());
        HelperMsgNotification.remove_place_notification(GROUP, ForumTopicPlace.ofTopic(LESSONS));
        assertEquals(Collections.emptyList(), posted());
    }

    /**
     * Rule 65 as a phone has it: a tap on the notification of a place takes it away and empties the list of what this
     * process posted, and a push handler in another process lists nothing, so the list says nothing of what else is
     * up. Opening Lessons then takes away its own notification and leaves General's and the other topic's; opening
     * General leaves the other topic's.
     */
    @Test
    public void opening_a_place_after_a_tap_leaves_the_notifications_of_the_other_places()
    {
        ForumTopicBook.offer(GROUP, LESSONS, topic("Lessons"));
        final String lessons = GROUP + "#" + LESSONS;
        final String questions = GROUP + "#" + QUESTIONS;
        assertEquals(PushPreviewReceiver.Outcome.SHOWN, wake(said("Salam", LESSONS, "Lessons")));
        assertEquals(PushPreviewReceiver.Outcome.SHOWN, wake(said("Salam", QUESTIONS, "Carried title")));
        assertEquals(PushPreviewReceiver.Outcome.SHOWN, wake(said("Salam", null, null)));
        assertEquals(tags(GROUP, lessons, questions), posted());

        tap(lessons);
        HelperMsgNotification.remove_place_notification(GROUP, ForumTopicPlace.ofTopic(LESSONS));
        assertEquals(tags(GROUP, questions), posted());

        tap(GROUP);
        HelperMsgNotification.remove_place_notification(GROUP, ForumTopicPlace.GENERAL);
        assertEquals(tags(questions), posted());
    }

    // ---- helpers ----

    /**
     * What the receiver makes of the preview, sealed for this device as the member's contact seals it. KHANDAQ (task
     * 57): with no push id, which only a text's preview to a person uses (PushRows.keep).
     */
    private PushPreviewReceiver.Outcome wake(final PushPreviewPayload p)
    {
        final byte[] key = PushPreviewCrypto.friendKey(PushPreviewStore.existingMasterKey(context),
                                                       PushPreviewCrypto.unhex(SENDER,
                                                                               PushPreviewCrypto.PUBLIC_KEY_BYTES));
        return (PushPreviewReceiver.Outcome) call(PushPreviewReceiver.class, "present",
                                                  new Class<?>[]{Context.class, String.class, String.class,
                                                                 String.class}, context, SENDER,
                                                  PushPreviewCrypto.seal(key, p.toJson()), null);
    }

    /** A text of the member in our group, in the topic {@code topic} titled {@code carried}; General's for null. */
    private static PushPreviewPayload said(final String words, final String topic, final String carried)
    {
        return saidIn(GROUP, CIRCLE, words, topic, carried);
    }

    private static PushPreviewPayload saidIn(final String group, final String name, final String words,
                                             final String topic, final String carried)
    {
        return inTopic(PushPreviewPayload.groupText(words, EVENTS.incrementAndGet(), MEMBER, "Member", nowS())
                                         .inGroup(name, group), topic, carried);
    }

    /** The same without the member's name. */
    private static PushPreviewPayload nameless(final String words, final String topic, final String carried)
    {
        return inTopic(PushPreviewPayload.groupText(words, EVENTS.incrementAndGet(), MEMBER, null, nowS())
                                         .inGroup(CIRCLE, GROUP), topic, carried);
    }

    /** A text that had to wait before it went: known by its member and its words, with no event key. */
    private static PushPreviewPayload waiting(final String words, final String topic)
    {
        return inTopic(PushPreviewPayload.waitingGroupText(words, MEMBER, "Member", nowS()).inGroup(CIRCLE, GROUP),
                       topic, null);
    }

    private static PushPreviewPayload inTopic(final PushPreviewPayload p, final String topic, final String carried)
    {
        return (topic != null) ? p.inForumTopic(topic, carried) : p;
    }

    private static PushPreviewPayload mentioning(final PushPreviewPayload p)
    {
        p.mention = 1;
        return p;
    }

    private static PushPreviewPayload late(final PushPreviewPayload p)
    {
        p.ts = nowS() - PushPreviewText.MAX_AGE_SECONDS - 3600L;
        return p;
    }

    private static long nowS()
    {
        return System.currentTimeMillis() / 1000L;
    }

    /** The copy of the mutes the receiver reads (PushPreviewPeers): the chat or the place {@code key} alone. */
    private void mutes(final String key, final long until)
    {
        PushPreviewStore.storeMutedUntil(context, Map.of(key, until));
    }

    /** The copy of the chats' own sounds the receiver reads: the chat {@code key} alone. */
    private void sounds(final String key, final String chatSound)
    {
        PushPreviewStore.storeChatSounds(context, Map.of(key, chatSound));
    }

    private void level(final int level)
    {
        PreferenceManager.getDefaultSharedPreferences(context).edit().putInt(NotificationPreference.KEY_LEVEL, level)
                         .commit();
    }

    private static ForumTopicListRules.Topic topic(final String title)
    {
        final byte[] opener = new byte[32];
        Arrays.fill(opener, (byte) 0x22);
        return new ForumTopicListRules.Topic(NOW_S, opener, NOW_S, new byte[0], title.getBytes(StandardCharsets.UTF_8),
                                             NOW_S, false);
    }

    private static String titled(final String group, final String place)
    {
        return NameRules.isolate(group) + " \u203A " + NameRules.isolate(place);
    }

    /** A string of the vectors, null for none. */
    private static String stringOrNull(final JsonObject o, final String key)
    {
        final JsonElement e = o.get(key);
        return ((e == null) || e.isJsonNull()) ? null : e.getAsString();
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

    /**
     * A tap on the notification of {@code key}: the system takes it away, as the notification cancels itself, and the
     * screen it opens empties the list of what this process posted (StartMainActivityWrapper).
     */
    private void tap(final String key)
    {
        NotificationGroup.cancel(nm, HelperMsgNotification.msg_notification_tag(key),
                                 HelperMsgNotification.MSG_NOTIFICATION_ID);
        HelperMsgNotification.change_msg_notification(NOTIFICATION_EDIT_ACTION_EMPTY_THE_LIST.value, "", null, null);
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

    /** The message notification of the key {@code key}, which has to be up. */
    private Notification notification(final String key)
    {
        final String tag = HelperMsgNotification.msg_notification_tag(key);
        for (final StatusBarNotification n : nm.getActiveNotifications())
        {
            if ((n.getId() == HelperMsgNotification.MSG_NOTIFICATION_ID) && tag.equals(n.getTag()))
            {
                return n.getNotification();
            }
        }
        throw new AssertionError("no notification under " + tag + ", only " + posted());
    }

    /** The one message notification up, whatever its key. */
    private Notification only()
    {
        final List<String> up = posted();
        assertEquals(String.valueOf(up), 1, up.size());
        for (final StatusBarNotification n : nm.getActiveNotifications())
        {
            if (n.getId() == HelperMsgNotification.MSG_NOTIFICATION_ID)
            {
                return n.getNotification();
            }
        }
        throw new AssertionError("none");
    }

    private static String title(final Notification n)
    {
        return String.valueOf(n.extras.getCharSequence(Notification.EXTRA_TITLE));
    }

    private static String body(final Notification n)
    {
        return String.valueOf(n.extras.getCharSequence(Notification.EXTRA_TEXT));
    }

    /** The key of the chat a tap on the notification opens. */
    private static String opens(final Notification n)
    {
        return shadowOf(n.contentIntent).getSavedIntent().getStringExtra(HelperMsgNotification.EXTRA_OPEN_CHAT_KEY);
    }

    private static Object call(final Class<?> type, final String name, final Class<?>[] types, final Object... args)
    {
        try
        {
            final Method method = type.getDeclaredMethod(name, types);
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
            throw new AssertionError("no " + type.getSimpleName() + "." + name + ": " + e, e);
        }
    }

    /**
     * The app's strings (GroupRelayedHistoryTest.AppStrings), and a colour for each colour of the app, which a unit
     * test has no resources for either: the receiver puts its notification in the accent.
     */
    static final class AppWords extends ContextWrapper
    {
        private final Resources resources;

        AppWords(final Context base)
        {
            super(base);
            final Resources strings = new GroupRelayedHistoryTest.AppStrings(base).getResources();
            final Resources system = base.getResources();
            resources = new Resources(system.getAssets(), system.getDisplayMetrics(), system.getConfiguration())
            {
                @Override
                public String getString(final int id)
                {
                    return strings.getString(id);
                }

                @Override
                public String getString(final int id, final Object... formatArgs)
                {
                    return strings.getString(id, formatArgs);
                }

                @Override
                public CharSequence getText(final int id)
                {
                    return strings.getText(id);
                }

                @Override
                public int getColor(final int id, final Resources.Theme theme)
                {
                    try
                    {
                        return super.getColor(id, theme);
                    }
                    catch (Resources.NotFoundException e)
                    {
                        return 0xFF1F7A4D;
                    }
                }
            };
        }

        @Override
        public Resources getResources()
        {
            return resources;
        }

        @Override
        public Context getApplicationContext()
        {
            return this;
        }
    }
}
