package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.Looper;

import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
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
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md section 5 and rule 60, docs/DESIGN-forward-multi.md section 8): a send
 * into a topic chosen before it goes reads whether that topic is closed to us off the main thread, just before it
 * goes, from what is held then, as the screen of a topic reads it. The main thread holds nothing of a group whose
 * topics changed while its screen was closed, and a topic closed since it was chosen took the files shared or
 * forwarded into it. A share of files reads it as they are opened (SharedSources.prepare), a forward and a share to
 * several chats once their messages are read (AirForwardSend.closedPlaces). Our role is asked as for a text; a read
 * that fails counts as closed. What is new is reached by name, so that these tests build on the code before it and
 * fail there (red first).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class TopicClosedSinceTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String PACKAGE = "com.zoffcc.applications.trifa.";
    private static final String GROUP = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff";
    private static final String OTHER = "ffeeddccbbaa99887766554433221100ffeeddccbbaa99887766554433221100";
    private static final String PERSON = "A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4";
    private static final String KITCHEN = "91afa260d5159acd";
    private static final String GARDEN = "71ff5caae09d3612";
    private static final String PANTRY = "0a1b2c3d4e5f6071";
    private static final long NOW_S = 1_798_106_400L;
    private static final long WAIT_MS = 5_000L;
    private static final String NOT_SENT = "Some files could not be prepared";
    /** A file a share may send without opening it first (SharedSources.isContent): it goes as it is. */
    private static final Uri FILE = Uri.parse("file:///storage/emulated/0/Download/g16-late.bin");

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();
    @Rule
    public final Screens screens = new Screens();
    private SQLiteDatabase db;
    private Connection sqldb;
    private AirLiveOverride.Source before;
    /** Our role in GROUP as toxcore gives it (AirGroupPanel.selfRole through AirLiveOverride). */
    private final int[] role = {AirGroupModel.ROLE_USER};
    /** True: the read of our role fails. */
    private final boolean[] roleFails = {false};

    @Before
    public void setUp()
    {
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        db.execSQL(ForumTopicBook.SCHEMA_SQL);
        sqldb = OrmaDatabase.sqldb;
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> {
        });
        ForumTopicPlaces.everythingGone();
        ForumTopicScreens.heldChanged(null);
        before = AirLiveOverride.source;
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
                if (roleFails[0])
                {
                    throw new IllegalStateException("the role could not be read");
                }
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
        AirLiveOverride.source = before;
        SharedSourcesApi.closeAllIfThere();
        ForumTopicPlaces.everythingGone();
        ForumTopicScreens.heldChanged(null);
        OrmaDatabase.sqldb = sqldb;
        db.close();
    }

    // ---- what is read ----

    /**
     * Rule 60 for a share of files (ShareActivity.closedSince): its preparation reads the place off the main thread
     * once the files are held, before they are handed to their send, which decides by it. Kitchen, closed since it was
     * chosen, reads closed; Garden, open, and no read (General, a person) read open; a read that fails, closed. The
     * opening of files with no read says nothing is closed, as before.
     */
    @Test
    public void a_share_into_a_topic_closed_since_it_was_chosen_reads_it_closed_off_the_main_thread() throws Exception
    {
        kitchenClosedSinceChosen();
        final Activity screen = screens.build(Activity.class).setup().get();
        final AtomicReference<Thread> readOn = new AtomicReference<>();
        final Object kitchen = handed(screen, () -> {
            readOn.set(Thread.currentThread());
            return readClosedToUs(GROUP, KITCHEN);
        });
        assertTrue("Kitchen, closed since it was chosen", SharedSourcesApi.placeClosed(kitchen));
        assertEquals(Collections.singletonList(FILE), SharedSourcesApi.uris(kitchen));
        assertNotNull("the place was read", readOn.get());
        assertNotSame("off the main thread", Looper.getMainLooper().getThread(), readOn.get());
        assertFalse("Garden, open", SharedSourcesApi.placeClosed(handed(screen, () -> readClosedToUs(GROUP, GARDEN))));
        assertFalse("no read", SharedSourcesApi.placeClosed(handed(screen, null)));
        assertTrue("a read that fails", SharedSourcesApi.placeClosed(handed(screen, () -> {
            throw new IllegalStateException("not read");
        })));
        final List<Object> sent = new ArrayList<>();
        assertTrue(SharedSourcesApi.awaitHanded(
                SharedSourcesApi.prepare(screen, Collections.singletonList(FILE), WAIT_MS, NOT_SENT, sent::add),
                WAIT_MS));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, sent.size());
        assertFalse("the opening as before", SharedSourcesApi.placeClosed(sent.get(0)));
    }

    /**
     * ForumTopicScreens.readClosedToUs, the read of both: from what is held now, on any thread, whatever the main
     * thread kept. A founder and a moderator still write, and a role toxcore does not say yet writes as in a group, as
     * closedToUs says for a text; an observer does not. General, none, a topic not held and a group without topics are
     * never closed. A read that fails is closed; the role is asked only of a topic closed.
     */
    @Test
    public void a_topic_closed_since_is_read_closed_by_what_is_held_now_and_a_read_that_fails_is_closed()
            throws Exception
    {
        kitchenClosedSinceChosen();
        assertTrue(readClosedToUs(GROUP, KITCHEN));
        assertTrue(offMain(() -> readClosedToUs(GROUP, KITCHEN)));
        assertTrue(readClosedToUs(GROUP.toUpperCase(Locale.ROOT), KITCHEN));
        for (final int writes : new int[]{AirGroupModel.ROLE_FOUNDER, AirGroupModel.ROLE_MODERATOR,
                                          AirGroupModel.ROLE_UNKNOWN})
        {
            role[0] = writes;
            assertFalse("role " + writes, readClosedToUs(GROUP, KITCHEN));
        }
        role[0] = AirGroupModel.ROLE_OBSERVER;
        assertTrue(readClosedToUs(GROUP, KITCHEN));
        role[0] = AirGroupModel.ROLE_USER;
        assertFalse(readClosedToUs(GROUP, GARDEN));
        assertFalse(readClosedToUs(GROUP, ForumTopicRules.GENERAL));
        assertFalse(readClosedToUs(GROUP, null));
        assertFalse(readClosedToUs(GROUP, PANTRY));
        assertFalse(readClosedToUs(OTHER, KITCHEN));
        assertFalse(readClosedToUs(null, KITCHEN));
        roleFails[0] = true;
        assertTrue("a read that fails", readClosedToUs(GROUP, KITCHEN));
        assertFalse("no role asked of a topic open", readClosedToUs(GROUP, GARDEN));
    }

    /**
     * Rule 60 for a forward and a share to several chats (AppSink.toGroup): AirForwardSend.closedPlaces, off the main
     * thread once their messages are read, names the chats whose topic is closed to us now; General, a group without
     * topics, a person and Saved Messages never; a manager none; a read that fails names its chat.
     */
    @Test
    public void a_forward_reads_the_topics_closed_since_they_were_chosen_off_the_main_thread() throws Exception
    {
        kitchenClosedSinceChosen();
        final AirForwardTargets.Chat group = chat(AirRepository.GROUP_PREFIX + GROUP, AirForwardTargets.Kind.GROUP);
        final AirForwardTargets.Chat kitchen = group.in(ForumTopicPlace.ofTopic(KITCHEN), "Kitchen");
        final AirForwardTargets.Chat other = chat(AirRepository.GROUP_PREFIX + OTHER, AirForwardTargets.Kind.GROUP);
        final AirForwardTargets.Chat person = chat(AirRepository.FRIEND_PREFIX + PERSON, AirForwardTargets.Kind.PERSON);
        final AirForwardTargets.Chat saved = chat(AirRepository.SAVED_ID, AirForwardTargets.Kind.SAVED);
        final List<AirForwardTargets.Chat> chosen = Arrays.asList(person, kitchen, saved, other);
        assertEquals(Collections.singleton(kitchen.id), offMain(() -> closedPlaces(chosen)));
        for (final AirForwardTargets.Chat open : new AirForwardTargets.Chat[]{
                group.in(ForumTopicPlace.ofTopic(GARDEN), "Garden"), group.in(ForumTopicPlace.GENERAL, "General"),
                group})
        {
            final List<AirForwardTargets.Chat> none = Arrays.asList(person, open, saved, other);
            assertEquals(Collections.emptySet(), offMain(() -> closedPlaces(none)));
        }
        role[0] = AirGroupModel.ROLE_MODERATOR;
        assertEquals(Collections.emptySet(), offMain(() -> closedPlaces(chosen)));
        role[0] = AirGroupModel.ROLE_USER;
        roleFails[0] = true;
        assertEquals(Collections.singleton(kitchen.id), offMain(() -> closedPlaces(chosen)));
    }

    // ---- the app (wiring) ----

    /**
     * Rule 60 for a share of files, its wiring: each opening of files names its chat and place (holdThen), whose read
     * goes to SharedSources.prepare; closedSince decides by what that read gave (ForwardIntoTopicTest), and nothing of
     * the share asks the main thread what it holds.
     */
    @Test
    public void the_share_decides_by_what_its_preparation_read()
    {
        final String share = bare(read(JAVA + "ShareActivity.java"));
        assertInOrder(body(share, "privatevoidholdThen(finalList<Uri>uris,finalStringid,"
                                  + "@NullablefinalForumTopicPlaceplace,finalSharedSources.Sendingsend)"),
                      "preparing=SharedSources.prepare(this,uris,SharedSources.OPEN_TIMEOUT_MS,"
                      + "getString(R.string.air_file_prepare_failed),closedRead(id,place),held->{");
        assertEquals("{finalStringtopic=topicOf(place);if((id==null)||!ForumTopicRules.isTopicId(topic)){returnnull;}"
                     + "return()->ForumTopicScreens.readClosedToUs(id,topic);}",
                     body(share, "staticBooleanSupplierclosedRead(@NullablefinalStringid,"
                                 + "@NullablefinalForumTopicPlaceplace)"));
        assertFalse(share.contains("ForumTopicScreens.closedToUs("));
        assertEquals(1, occurrences(share, "SharedSources.prepare("));
        assertEquals(1, occurrences(share, "privatevoidholdThen("));
    }

    /**
     * Rule 60 for a forward and a share to several chats, their wiring: closedPlaces reads every chat chosen as the
     * screen of a topic reads it, before the send is posted to the main thread: on the thread that copied the files
     * shared, and on one of its own for a text shared (the forward's, ForwardIntoTopicTest). The send decides by it
     * alone (AppSink.toGroup).
     */
    @Test
    public void a_forward_and_a_share_to_several_chats_read_the_topics_chosen_before_they_post()
    {
        final String send = bare(read(JAVA + "AirForwardSend.java"));
        assertInOrder(send, "@WorkerThreadstaticSet<String>closedPlaces(finalList<AirForwardTargets.Chat>chosen){",
                      "if((chat.kind==AirForwardTargets.Kind.GROUP)&&ForumTopicScreens.readClosedToUs("
                      + "chat.id.substring(AirRepository.GROUP_PREFIX.length()),chat.topic())){closed.add(chat.id);}");
        assertFalse(send.contains("ForumTopicScreens.closedToUs("));
        final String to = body(bare(read(JAVA + "ShareActivity.java")), "privatevoidshareTo(");
        assertInOrder(to, "if(words){",
                      "finalThreadread=newThread(()->{finalSet<String>closed=AirForwardSend.closedPlaces(chats);"
                      + "runOnUiThread(()->ShareTold.landed(mark,app,",
                      "AirForwardSend.sendReady(where,ready,chats,comment,closed,done)",
                      "},\"khandaq-share-words\");",
                      "AirForwardSend.sharedFiles(app,safe);",
                      "finalSet<String>closed=AirForwardSend.closedPlaces(chats);runOnUiThread(()->{",
                      "ShareTold.landed(mark,app,",
                      "AirForwardSend.sendReady(where,ready,chats,comment,closed,done)",
                      "},\"khandaq-share-copy\");");
        assertEquals(2, occurrences(to, "AirForwardSend.sendReady("));
    }

    // ---- parts ----

    /**
     * Kitchen and Garden held open, Kitchen read as the place of a send was chosen (off the main thread, as the picker
     * reads its places), then closed since: what is held changes (ForumTopics takes the close), and the main thread
     * holds nothing of the group any more, its screen closed.
     */
    private void kitchenClosedSinceChosen() throws Exception
    {
        ForumTopicBook.offer(GROUP, KITCHEN, topic("Kitchen", NOW_S, false));
        ForumTopicBook.offer(GROUP, GARDEN, topic("Garden", NOW_S, false));
        ForumTopicScreens.heldChanged(GROUP);
        assertFalse(offMain(() -> ForumTopicScreens.closedToUs(GROUP, KITCHEN)));
        assertNotNull("read as it was chosen", ForumTopicScreens.heldIfRead(GROUP));
        ForumTopicBook.offer(GROUP, KITCHEN, topic("Kitchen", NOW_S + 60, true));
        ForumTopicScreens.heldChanged(GROUP);
        assertNull(ForumTopicScreens.heldIfRead(GROUP));
        // What the share and the forward asked on the main thread: nothing is read there, so the topic went as open.
        assertFalse(ForumTopicScreens.closedToUs(GROUP, KITCHEN));
    }

    /** The files of a share prepared with {@code read}: what was handed to their send on the main thread. */
    private static Object handed(final Activity screen, final BooleanSupplier read)
    {
        final List<Object> sent = new ArrayList<>();
        final Object preparation = SharedSourcesApi.prepare(screen, Collections.singletonList(FILE), WAIT_MS, NOT_SENT,
                                                            read, sent::add);
        assertTrue("the opening ended", SharedSourcesApi.awaitHanded(preparation, WAIT_MS));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, sent.size());
        return sent.get(0);
    }

    private static ForumTopicListRules.Topic topic(final String title, final long stateAt, final boolean closed)
    {
        final byte[] opener = new byte[32];
        Arrays.fill(opener, (byte) 0x22);
        return new ForumTopicListRules.Topic(NOW_S, opener, NOW_S, new byte[0], title.getBytes(StandardCharsets.UTF_8),
                                             stateAt, closed);
    }

    private static AirForwardTargets.Chat chat(final String id, final AirForwardTargets.Kind kind)
    {
        return new AirForwardTargets.Chat(id, kind, "A chat", false, 0, 0L, "", AirForwardTargets.Gone.NONE, null);
    }

    private static <T> T offMain(final Callable<T> call) throws Exception
    {
        final ExecutorService off = Executors.newSingleThreadExecutor();
        try
        {
            return off.submit(call).get(10, TimeUnit.SECONDS);
        }
        finally
        {
            off.shutdownNow();
        }
    }

    /** ForumTopicScreens.readClosedToUs, by name. */
    private static boolean readClosedToUs(final String groupId, final String topicId)
    {
        return (Boolean) call("ForumTopicScreens", "readClosedToUs", new Class<?>[]{String.class, String.class},
                              groupId, topicId);
    }

    /** AirForwardSend.closedPlaces, by name. */
    @SuppressWarnings("unchecked")
    private static Set<String> closedPlaces(final List<AirForwardTargets.Chat> chosen)
    {
        return (Set<String>) call("AirForwardSend", "closedPlaces", new Class<?>[]{List.class}, chosen);
    }

    private static Object call(final String type, final String name, final Class<?>[] params, final Object... args)
    {
        final Method method;
        try
        {
            method = Class.forName(PACKAGE + type).getDeclaredMethod(name, params);
        }
        catch (ClassNotFoundException | NoSuchMethodException e)
        {
            throw new AssertionError(type + " has no " + name + " yet", e);
        }
        method.setAccessible(true);
        try
        {
            return method.invoke(null, args);
        }
        catch (IllegalAccessException e)
        {
            throw new AssertionError(e);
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
            throw new AssertionError(cause);
        }
    }

    /** How many times {@code part} stands in {@code text}. */
    private static int occurrences(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1))
        {
            n++;
        }
        return n;
    }
}
