package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.view.Menu;
import android.view.MenuItem;
import android.view.SubMenu;
import android.view.View;

import androidx.appcompat.widget.PopupMenu;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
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
import java.util.Locale;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rules 66 and 67): the mute of a topic on Android. Each topic but
 * General has a mute of its own on this device, kept by the key of its place, with the choices of a chat's mute and no
 * sound of its own; a topic not held keeps it in a row of the mute alone, a topic that went keeps it, and leaving the
 * group forgets it. It holds back a message of the topic, but for a mention of us, which gets through it as through
 * the group's, and in Khandaq Community through neither. A long press on a topic's row offers it to every member,
 * after what a manager is offered there; General's row offers nothing, its mute is the group's. The copy the push
 * preview handler reads holds it by the key of the place. What is new is reached by reflection, so that these were
 * written, and ran red, before it was there.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ForumTopicMuteTest
{
    private static final String GROUP = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff";
    private static final String LESSONS = "91afa260d5159acd";
    private static final String QUESTIONS = "71ff5caae09d3612";
    private static final long NOW_S = 1_798_106_400L;
    private static final String NOTIFY = "com.zoffcc.applications.trifa.ForumTopicNotify";

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private Connection savedConnection;
    private OrmaDatabase savedOrma;
    private Context context;
    private ChatMuteMenu.Writer savedWriter;
    private AirLiveOverride.Source savedSource;
    /** Our role in the group, as toxcore would give it. */
    private final int[] role = {AirGroupModel.ROLE_USER};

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
        final GroupDB g = new GroupDB();
        g.group_identifier = GROUP;
        g.name = "Group";
        g.who_invited__tox_public_key_string = "";
        TrifaToxService.orma.insertIntoGroupDB(g);
        savedWriter = ChatMuteMenu.writer;
        savedSource = AirLiveOverride.source;
        AirLiveOverride.source = new AirLiveOverride.Source()
        {
            @Override
            public boolean ownsFriend(final String publicKey)
            {
                return false;
            }

            @Override
            public boolean ownsGroup(final String groupId)
            {
                return GROUP.equalsIgnoreCase(groupId);
            }

            @Override
            public boolean groupConnected(final String groupId)
            {
                return true;
            }

            @Override
            public int groupSelfRole(final String groupId)
            {
                return role[0];
            }

            @Override
            public String groupSelfPublicKey(final String groupId)
            {
                return null;
            }

            @Override
            public List<HelperGroup.GroupMemberDisplay> groupMembers(final String groupId)
            {
                return Collections.emptyList();
            }

            @Override
            public long[] groupCounts(final String groupId)
            {
                return new long[]{1, 0};
            }
        };
    }

    @After
    public void tearDown()
    {
        AirLiveOverride.source = savedSource;
        ChatMuteMenu.writer = savedWriter;
        ForumTopicPlaces.everythingGone();
        ForumTopicScreens.heldChanged(null);
        OrmaDatabase.sqldb = savedConnection;
        TrifaToxService.orma = savedOrma;
        db.close();
    }

    /**
     * Rule 66: a topic's own mute is kept by the key of its place and read back by it, the group's apart. A topic not
     * held keeps it in a row of the mute alone and is not held for it (rule 40); an unmute takes that row away, and a
     * topic held keeps its row. Nothing is kept for a key of no topic: the group's, General's.
     */
    @Test
    public void a_topics_own_mute_is_kept_by_its_place_and_an_unmute_takes_a_row_of_the_mute_alone_away()
    {
        final ChatMuteStore.Kind topic = ChatMuteStore.Kind.valueOf("TOPIC");
        final long nowS = ChatMute.nowSec();
        hold(LESSONS, NOW_S);
        ChatMuteStore.set(topic, place(LESSONS), nowS + 3600L);
        ChatMuteStore.set(topic, place(QUESTIONS), ChatMute.FOREVER);
        assertEquals(nowS + 3600L, ChatMuteStore.read(topic, place(LESSONS)));
        assertEquals(ChatMute.FOREVER, ChatMuteStore.read(topic, place(QUESTIONS)));
        assertEquals("the key of the place, whatever the case of the group's id", ChatMute.FOREVER,
                     ChatMuteStore.read(topic, GROUP.toUpperCase(Locale.ROOT) + "#" + QUESTIONS));
        assertEquals(Collections.singleton(LESSONS), ForumTopicBook.held(GROUP).keySet());
        assertEquals("Lessons", ForumTopicBook.held(GROUP).get(LESSONS).titleText());
        assertEquals(2, rowsOfTopics());
        assertEquals("the group's mute is another", 0L, ChatMuteStore.read(ChatMuteStore.Kind.GROUP, GROUP));

        ChatMuteStore.set(topic, place(LESSONS), 0L);
        ChatMuteStore.set(topic, place(QUESTIONS), 0L);
        assertEquals(0L, ChatMuteStore.read(topic, place(LESSONS)));
        assertEquals(0L, ChatMuteStore.read(topic, place(QUESTIONS)));
        assertEquals(1, rowsOfTopics());
        assertEquals(Collections.singleton(LESSONS), ForumTopicBook.held(GROUP).keySet());

        ChatMuteStore.set(topic, GROUP, ChatMute.FOREVER);
        ChatMuteStore.set(topic, GROUP + "#" + ForumTopicRules.GENERAL, ChatMute.FOREVER);
        assertEquals(1, rowsOfTopics());
        assertEquals(0L, ChatMuteStore.read(topic, GROUP));
        assertEquals(0L, ChatMuteStore.read(ChatMuteStore.Kind.GROUP, GROUP));
    }

    /**
     * Rules 66, 19 and 21: a topic that went, as a new one made 101, keeps its mute here; leaving the group forgets the
     * mutes of its topics with them, and so does a profile imported over this one.
     */
    @Test
    public void a_topic_that_went_keeps_its_mute_and_leaving_the_group_forgets_it()
    {
        final ChatMuteStore.Kind topic = ChatMuteStore.Kind.valueOf("TOPIC");
        for (int i = 0; i < ForumTopicListRules.LIMIT_TOPICS; i++)
        {
            hold(numbered(i), NOW_S + i);
        }
        final String last = numbered(ForumTopicListRules.LIMIT_TOPICS - 1);
        ChatMuteStore.set(topic, place(last), ChatMute.FOREVER);
        // A topic opened before every one held makes 101: the one opened last goes.
        hold(LESSONS, NOW_S - 1L);
        final Map<String, ForumTopicListRules.Topic> held = ForumTopicBook.held(GROUP);
        assertEquals(ForumTopicListRules.LIMIT_TOPICS, held.size());
        assertFalse(held.containsKey(last));
        assertTrue(held.containsKey(LESSONS));
        assertEquals(ChatMute.FOREVER, ChatMuteStore.read(topic, place(last)));

        ForumTopicBook.forget(GROUP);
        assertEquals(0L, ChatMuteStore.read(topic, place(last)));
        assertEquals(0, rowsOfTopics());

        ChatMuteStore.set(topic, place(QUESTIONS), ChatMute.FOREVER);
        assertEquals(ChatMute.FOREVER, ChatMuteStore.read(topic, place(QUESTIONS)));
        ForumTopicBook.everythingGone();
        assertEquals(0L, ChatMuteStore.read(topic, place(QUESTIONS)));
    }

    /**
     * Rule 67: a topic's own mute holds back a message of the topic while it holds, for good or for a time; a mention
     * of us gets through it, as through the group's, but not in Khandaq Community. A mute that ended holds back
     * nothing, nor does a topic with none, and General has none of its own.
     */
    @Test
    public void a_topics_mute_holds_back_its_messages_but_a_mention_of_us_gets_through_but_in_the_community()
            throws Exception
    {
        final long nowS = ChatMute.nowSec();
        muteHere(db, GROUP, LESSONS, ChatMute.FOREVER);
        muteHere(db, GROUP, QUESTIONS, nowS + 600L);
        assertTrue(holdsBack(GROUP, LESSONS, false));
        assertTrue(holdsBack(GROUP.toUpperCase(Locale.ROOT), LESSONS, false));
        assertTrue(holdsBack(GROUP, QUESTIONS, false));
        assertFalse("a mention gets through", holdsBack(GROUP, LESSONS, true));
        assertFalse("General has none of its own", holdsBack(GROUP, null, false));
        assertFalse(holdsBack(GROUP, "0123456789abcdef", false));

        muteHere(db, GROUP, QUESTIONS, nowS - 1L);
        assertFalse("its time is over", holdsBack(GROUP, QUESTIONS, false));

        muteHere(db, KhandaqCommunity.CHAT_ID.toLowerCase(Locale.ROOT), LESSONS, ChatMute.FOREVER);
        assertTrue(holdsBack(KhandaqCommunity.CHAT_ID, LESSONS, false));
        assertTrue("no mention gets through in the Community", holdsBack(KhandaqCommunity.CHAT_ID, LESSONS, true));
    }

    /**
     * Rule 66: Mute notifications of a topic has the choices of a chat's mute, Unmute first while it holds, then the
     * fixed times, Until a date and time and Forever, and no sound: a topic sounds as its group (rule 3), whose menu
     * keeps its sounds. A choice goes to the store as the topic's, by the key of its place.
     */
    @Test
    public void mute_notifications_of_a_topic_has_the_choices_of_a_chats_mute_and_no_sound()
    {
        final ChatMuteStore.Kind topic = ChatMuteStore.Kind.valueOf("TOPIC");
        final Menu muted = menu();
        ChatMuteMenu.add(context, muted, new ChatMuteMenu.Chat(topic, place(LESSONS), ChatMute.FOREVER,
                                                               ChatSound.DEFAULT), null);
        assertEquals(1, muted.size());
        assertEquals(context.getString(R.string.air_mute_menu), muted.getItem(0).getTitle().toString());
        final List<Integer> times = new ArrayList<>();
        for (int i = 0; i < ChatMute.FOR_SECONDS.length; i++)
        {
            times.add(ChatMuteMenu.ID_FOR + i);
        }
        final List<Integer> whileMuted = new ArrayList<>(Collections.singletonList(ChatMuteMenu.ID_UNMUTE));
        whileMuted.addAll(times);
        whileMuted.addAll(Arrays.asList(ChatMuteMenu.ID_UNTIL_DATE, ChatMuteMenu.ID_FOREVER));
        assertEquals(whileMuted, ids(muted.getItem(0).getSubMenu()));

        final Menu notMuted = menu();
        ChatMuteMenu.add(context, notMuted, new ChatMuteMenu.Chat(topic, place(LESSONS), 0L, ChatSound.DEFAULT),
                         null);
        final SubMenu choices = notMuted.getItem(0).getSubMenu();
        assertEquals(whileMuted.subList(1, whileMuted.size()), ids(choices));

        final List<Object[]> written = new ArrayList<>();
        ChatMuteMenu.writer = (kind, key, mutedUntil, then) -> written.add(new Object[]{kind, key, mutedUntil});
        final long before = ChatMute.nowSec();
        assertTrue(choices.performIdentifierAction(ChatMuteMenu.ID_FOR, 0));
        assertEquals(1, written.size());
        assertEquals(topic, written.get(0)[0]);
        assertEquals(place(LESSONS), written.get(0)[1]);
        final long until = (Long) written.get(0)[2];
        assertTrue(until + " for an hour", (until >= before + 3600L) && (until <= ChatMute.nowSec() + 3600L));

        final Menu group = menu();
        ChatMuteMenu.add(context, group, new ChatMuteMenu.Chat(ChatMuteStore.Kind.GROUP, GROUP, 0L,
                                                               ChatSound.DEFAULT), null);
        final List<Integer> ofGroup = ids(group.getItem(0).getSubMenu());
        assertTrue(ofGroup.containsAll(Arrays.asList(ChatMuteMenu.ID_CHOOSE_SOUND, ChatMuteMenu.ID_SOUND_OFF,
                                                     ChatMuteMenu.ID_VIBRATE_ONLY)));
    }

    /**
     * Rules 54 and 66: a long press on the row of a topic offers Mute notifications of the topic to every member, after
     * Rename topic and Close topic for a manager; the row of General offers nothing, its mute being the group's, and a
     * member of a group left has no mute of a topic to change.
     */
    @Test
    public void a_long_press_on_a_topics_row_offers_its_mute_to_every_member_and_generals_row_nothing()
            throws Exception
    {
        final Method rowItems = ForumTopicManage.class.getDeclaredMethod("rowItems", Context.class, Menu.class,
                                                                         String.class, ForumTopicPlace.class);
        rowItems.setAccessible(true);
        final ForumTopicPlace lessons = ForumTopicPlace.ofTopic(LESSONS);

        role[0] = AirGroupModel.ROLE_USER;
        final Menu member = menu();
        assertTrue((Boolean) rowItems.invoke(null, context, member, GROUP, lessons));
        assertEquals(1, member.size());
        assertEquals(context.getString(R.string.air_mute_menu), member.getItem(0).getTitle().toString());
        assertFalse(ids(member.getItem(0).getSubMenu()).contains(ChatMuteMenu.ID_CHOOSE_SOUND));

        role[0] = AirGroupModel.ROLE_MODERATOR;
        final Menu manager = menu();
        assertTrue((Boolean) rowItems.invoke(null, context, manager, GROUP, lessons));
        assertEquals(3, manager.size());
        assertEquals(R.id.forum_topic_rename, manager.getItem(0).getItemId());
        assertEquals(R.id.forum_topic_close, manager.getItem(1).getItemId());
        assertTrue(manager.getItem(2).hasSubMenu());

        final Menu general = menu();
        assertFalse((Boolean) rowItems.invoke(null, context, general, GROUP, ForumTopicPlace.GENERAL));
        assertEquals(0, general.size());

        TrifaToxService.orma.updateGroupDB().group_identifierEq(GROUP).group_we_left(true).execute();
        role[0] = AirGroupModel.ROLE_USER;
        final Menu left = menu();
        assertFalse((Boolean) rowItems.invoke(null, context, left, GROUP, lessons));
        assertEquals(0, left.size());
    }

    /**
     * Rule 67, for rule 68: the copy of the mutes the push preview handler reads holds a topic's own mute by the key of
     * its place, as a chat's by its key, so that a preview of a muted topic can be held back; the group stays as its
     * own mute says.
     */
    @Test
    public void the_copy_the_push_preview_reads_holds_the_mute_of_a_topic_by_its_place() throws Exception
    {
        final long nowS = ChatMute.nowSec();
        muteHere(db, GROUP, LESSONS, ChatMute.FOREVER);
        muteHere(db, GROUP, QUESTIONS, nowS + 600L);
        final Method refresh = PushPreviewPeers.class.getDeclaredMethod("refreshMutedChatsNow", Context.class);
        refresh.setAccessible(true);
        refresh.invoke(null, context);
        assertTrue(PushPreviewStore.isMuted(context, place(LESSONS)));
        assertTrue(PushPreviewStore.isMuted(context, place(QUESTIONS).toUpperCase(Locale.ROOT)));
        assertFalse(PushPreviewStore.isMuted(context, GROUP));
        assertFalse(PushPreviewStore.isMuted(context, GROUP + "#0123456789abcdef"));
    }

    // ---- the fixtures ----

    /**
     * This device's own mute of the topic of the group, written as its table keeps it (ForumTopicBook): on the row of
     * a topic held, else in a row of the mute alone. The screens read it again.
     */
    static void muteHere(final SQLiteDatabase db, final String group, final String topic, final long mutedUntil)
    {
        db.execSQL("INSERT OR IGNORE INTO " + ForumTopicBook.TABLE + " (group_identifier, topic_id) VALUES (?, ?)",
                   new Object[]{group, topic});
        db.execSQL("UPDATE " + ForumTopicBook.TABLE + " SET muted_until = ? WHERE group_identifier = ?"
                   + " AND topic_id = ?", new Object[]{mutedUntil, group, topic});
        ForumTopicScreens.heldChanged(group);
    }

    /** The topic held as one opened, named Lessons and open at {@code atS}. */
    private static void hold(final String topic, final long atS)
    {
        final byte[] opener = new byte[32];
        Arrays.fill(opener, (byte) 0x22);
        final ForumTopicListRules.Offer offer = ForumTopicBook.offer(
                GROUP, topic, new ForumTopicListRules.Topic(atS, opener, atS,
                                                            "\uD83D\uDCDA".getBytes(StandardCharsets.UTF_8),
                                                            "Lessons".getBytes(StandardCharsets.UTF_8), atS, false));
        assertEquals(topic, ForumTopicListRules.TAKEN, offer.outcome);
    }

    private static String numbered(final int i)
    {
        return String.format(Locale.ROOT, "%016x", 0x5000L + i);
    }

    private static String place(final String topic)
    {
        return ForumTopicPlace.ofTopic(topic).chatId(GROUP);
    }

    private int rowsOfTopics()
    {
        return (int) android.database.DatabaseUtils.queryNumEntries(db, ForumTopicBook.TABLE);
    }

    private Menu menu()
    {
        return new PopupMenu(context, new View(context)).getMenu();
    }

    private static List<Integer> ids(final SubMenu sub)
    {
        final List<Integer> out = new ArrayList<>();
        for (int i = 0; i < sub.size(); i++)
        {
            final MenuItem item = sub.getItem(i);
            if (item.isVisible())
            {
                out.add(item.getItemId());
            }
        }
        return out;
    }

    private static boolean holdsBack(final String groupId, final String topic, final boolean mentionsUs)
            throws Exception
    {
        final Method m = Class.forName(NOTIFY).getDeclaredMethod("holdsBack", String.class, String.class,
                                                                 boolean.class);
        m.setAccessible(true);
        try
        {
            return (Boolean) m.invoke(null, groupId, topic, mentionsUs);
        }
        catch (InvocationTargetException e)
        {
            throw new AssertionError(e.getCause());
        }
    }
}
