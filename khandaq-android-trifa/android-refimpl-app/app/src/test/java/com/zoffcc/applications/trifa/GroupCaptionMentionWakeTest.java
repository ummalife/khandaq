package com.zoffcc.applications.trifa;

import android.content.Context;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.trifa.GroupCaptionMentionsTest.Tox;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static com.zoffcc.applications.trifa.GroupCaptionMentionsTest.PERSON_A;
import static com.zoffcc.applications.trifa.GroupCaptionMentionsTest.PERSON_B;
import static com.zoffcc.applications.trifa.GroupCaptionMentionsTest.PERSON_C;
import static com.zoffcc.applications.trifa.GroupCaptionMentionsTest.block;
import static com.zoffcc.applications.trifa.GroupCaptionMentionsTest.key;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

/**
 * KHANDAQ (GRP-38, docs/DESIGN-group-mentions-hidden.md section 4.1, docs/PUSH_PREVIEWS.md): the wakes of our caption
 * with the block Send made, as the app sends them. The wake of its file names nobody; the wake of the caption, sent by
 * the group's flush at the file's offer, carries "m": 1 to the contact of a member its block names who is away, and
 * nothing to the others, its words shown without the block; the wake of an album shows its caption without the block.
 * In a private group rule 7 keeps the wake of the caption to the members its file goes to, whomever its block names
 * (DESIGN-ngc-signed-history-sync.md section 12). Each of personA, personB and personC has a contact of ours that
 * claimed it (packet 190/03) and gave us its K and its address; toxcore has none of them online, and the relay of the
 * test answers every wake, opening its preview with the K of its contact. Tox below is GroupCaptionMentionsTest.Tox;
 * the rest is the app's, the wakes too, from PushPreviewSender to WakeService.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupCaptionMentionsTest.Tox.class})
public class GroupCaptionMentionWakeTest
{
    private static final String CONTACT_A = key("FA");
    private static final String CONTACT_B = key("FB");
    private static final String CONTACT_C = key("FC");
    private static final int PRIVATE = ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PRIVATE.value;
    /** The paths keep what they know per group and per file: every test has a group and files of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();
    private static final AtomicInteger FILES = new AtomicInteger();
    /** toxcore gives a group a new number at every join. */
    private static final AtomicLong GROUP_NUMBERS = new AtomicLong(3900L);

    private InMemoryOrma db;
    private final GroupCaptionMentionsTest.App app = new GroupCaptionMentionsTest.App();
    private final Relay relay = new Relay();
    private Context contextWas;
    private boolean pushWas;
    /** The group toxcore knows, connected, with personA, personB and personC in it besides us. */
    private String group;
    /** A time a minute ago, from which the tests date their rows. */
    private long start;
    /** The dates of the rows of captions the test wrote, each held until its file's offer (GroupCaptionHold). */
    private final List<Long> held = new ArrayList<>();
    /** What rule 7 reads of the group (GroupFileHolderServe.Device): public, not held Visible, as it starts. */
    private volatile boolean privateGroup = false;
    /** When this device first ran with the rule, in Unix seconds: a week before the files of the tests. */
    private volatile long ruleSince;
    /** When this device first saw each member in the group, in ms, by its key. */
    private final Map<String, Long> firstSights = new ConcurrentHashMap<>();

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        group = app.start(db, 0x3C, GROUPS.incrementAndGet(), GROUP_NUMBERS.incrementAndGet(),
                          GroupCaptionMentionsTest.PUBLIC);
        start = System.currentTimeMillis() - 60_000L;
        ruleSince = start / 1000L - 7L * GroupFileHolderServe.DAY_SECONDS;
        // personB was first seen here before the files of the tests, personA and personC after them.
        firstSights.put(PERSON_B, start - 7_200_000L);
        firstSights.put(PERSON_A, start + 60_000L);
        firstSights.put(PERSON_C, start + 60_000L);
        GroupFileHolderServe.useForTest(device());
        contextWas = MainActivity.context_s;
        MainActivity.context_s = RuntimeEnvironment.getApplication();
        pushWas = MainActivity.PREF__use_push_service;
        MainActivity.PREF__use_push_service = true;
        WakeService.useForTest(new WakeService(new WakeAddressBook(new WakeAddressBook.Store()
        {
            private volatile String text;

            @Override
            public String load()
            {
                return text;
            }

            @Override
            public void save(final String text)
            {
                this.text = text;
            }
        }), relay, relay, relay));
        contact(CONTACT_A, PERSON_A, 0x1A, "fa");
        contact(CONTACT_B, PERSON_B, 0x1B, "fb");
        contact(CONTACT_C, PERSON_C, 0x1C, "fc");
    }

    @After
    public void tearDown() throws Exception
    {
        GroupCaptionMentionsTest.quiet();
        for (final long at : held)
        {
            GroupCaptionHold.drop(group, at);
        }
        // The database goes first: a wake asked after the test finds no contact to go to.
        app.stop();
        MainActivity.PREF__use_push_service = pushWas;
        MainActivity.context_s = contextWas;
        for (final String contact : new String[]{CONTACT_A, CONTACT_B, CONTACT_C})
        {
            MainActivity.cache_pubkey_fnum.remove(contact);
        }
        GroupFileHolderServe.useForTest(null);
        WakeService.useForTest(null);
        relay.stop();
    }

    /**
     * personA and personB away, personC online. The wake of the photo goes to the contacts of personA and personB and
     * names nobody; that of its caption "@personA @personC see the sea", at the photo's offer, says "m": 1 to the
     * contact of personA alone, and its words without the block.
     */
    @Test(timeout = 60_000L)
    public void the_wake_of_the_caption_names_the_member_its_block_names_and_that_of_its_file_nobody()
            throws Exception
    {
        Tox.AWAY.addAll(Arrays.asList(3L, 4L));
        final GroupMessage photo = ourFile(start);
        PushPreviewSender.wakeForGroupFile(photo, Tox.group);
        assertEquals("the photo's own wake names nobody", Arrays.asList(CONTACT_A + " m=null", CONTACT_B + " m=null"),
                     said(relay.awaitWakes(2)));

        final String words = "@personA @personC see the sea";
        final String caption = MediaSendPreviewHelper.groupCaptionAtSend(words, group, null, 1, false);
        final List<Long> rows = MediaSendPreviewHelper.writeWaitingGroupCaption(group, caption, photo.sent_timestamp,
                                                                                null);
        held.addAll(rows);
        GroupCaptionMentionsTest.waiting(photo, caption, rows);
        relay.clear();
        OutgoingAttachmentQueue.groupFileOffered(group, photo.msg_id_hash);
        final List<Wake> wakes = relay.awaitWakes(2);
        assertEquals("the caption's wake names personA to the contact of personA", Arrays.asList(
                CONTACT_A + " m=1", CONTACT_B + " m=null"), said(wakes));
        for (final Wake wake : wakes)
        {
            assertEquals("its words, without the block", words, wake.payload.body);
        }
    }

    /**
     * A private group where rule 7 decided for our photo: it goes to personB alone, first seen before it, and so do the
     * wakes of the photo and of its caption, though its block names personC, away too: no wake of personC, and none
     * with "m" to personB, whom the block does not name.
     */
    @Test(timeout = 60_000L)
    public void under_rule_7_the_caption_wakes_only_whom_its_file_goes_to_whomever_its_block_names() throws Exception
    {
        privateGroup = true;
        HelperGroup.new_or_updated_group(Tox.group, "", group, PRIVATE);
        Tox.AWAY.addAll(Arrays.asList(3L, 4L, 5L));
        final GroupMessage photo = ourFile(start);
        // An attempt of its send began, rule 7 deciding for it, as NgcGroupFileTransfer tells the run.
        OutgoingAttachmentQueue.keepRule7Decision(photo.group_identifier, photo.msg_id_hash, true);
        PushPreviewSender.wakeForGroupFile(photo, Tox.group);
        assertEquals("the photo's own wake: personB alone", Collections.singletonList(CONTACT_B + " m=null"),
                     said(relay.awaitWakes(1)));

        final String caption = block(PERSON_C, "personC") + "@personC see the sea";
        final List<Long> rows = MediaSendPreviewHelper.writeWaitingGroupCaption(group, caption, photo.sent_timestamp,
                                                                                null);
        held.addAll(rows);
        GroupCaptionMentionsTest.waiting(photo, caption, rows);
        relay.clear();
        OutgoingAttachmentQueue.groupFileOffered(group, photo.msg_id_hash);
        assertEquals("its caption's wake: personB alone, with no m", Collections.singletonList(CONTACT_B + " m=null"),
                     said(relay.awaitWakes(1)));
    }

    /**
     * The one wake of an album, by its item 0, shows the caption Send made without its block (MediaAlbumSend.captionOf
     * keeps the block for the caption that goes).
     */
    @Test(timeout = 60_000L)
    public void the_wake_of_an_album_shows_its_caption_without_the_block() throws Exception
    {
        Tox.AWAY.addAll(Arrays.asList(3L, 4L));
        final String words = "@personA the sea";
        final MediaAlbum.Plan album = MediaAlbumSend.planForNames(Arrays.asList("1.jpg", "2.jpg"),
                                                                  Arrays.asList(false, false),
                                                                  block(PERSON_A, "personA") + words);
        assertNotNull(album);
        PushPreviewSender.wakeForGroupFile(GroupCaptionMentionsTest.App.ourFile(db, group, album.itemIds.get(0), start),
                                           Tox.group);
        final List<Wake> wakes = relay.awaitWakes(2);
        assertEquals(Arrays.asList(CONTACT_A, CONTACT_B), contactsOf(wakes));
        for (final Wake wake : wakes)
        {
            assertEquals("its caption, without the block", words, wake.payload.albumCaption);
        }
    }

    // ---- helpers ----

    /**
     * Our contact {@code contact}, which claimed {@code member} in the group (its set of packet 190/03), with its K
     * made of {@code k} and its address on our relay, of route ending {@code route}.
     */
    private void contact(final String contact, final String member, final int k, final String route)
    {
        final FriendList friend = new FriendList();
        friend.tox_public_key_string = contact;
        friend.push_url = "https://push.khandaq.org/wake?r=0123456789abcdef0123456789abcd" + route
                          + "&cap=Qk3vN0b1Xc8sY2pL7tR5wE9uI4oA6zD1fG3hJ5kM7n0";
        db.insertIntoFriendList(friend);
        final byte[] key = new byte[PushPreviewCrypto.KEY_BYTES];
        Arrays.fill(key, (byte) k);
        PushPreviewStore.storePeerKey(RuntimeEnvironment.getApplication(), contact, key);
        final byte[] hash = PushPreviewCrypto.presenceHash(
                PushPreviewCrypto.unhex(group, PushPreviewCrypto.CHAT_ID_BYTES),
                PushPreviewCrypto.unhex(member, PushPreviewCrypto.PUBLIC_KEY_BYTES));
        assertNotNull(hash);
        PushPreviewStore.storeWakeSet(RuntimeEnvironment.getApplication(), contact,
                                      Collections.singletonList(PushPreviewCrypto.hex(hash)));
        relay.contact(contact, friend.push_url, key);
        MainActivity.cache_pubkey_fnum.remove(contact);
    }

    /** The row of a photo of ours in the group, as a send writes it. */
    private GroupMessage ourFile(final long sentTimestamp)
    {
        return GroupCaptionMentionsTest.App.ourFile(
                db, group, String.format(Locale.ROOT, "%064X", 0xD90000L + FILES.incrementAndGet()), sentTimestamp);
    }

    /** "contact m=..." of each wake, in order of the contacts. */
    private static List<String> said(final List<Wake> wakes)
    {
        final List<String> out = new ArrayList<>();
        for (final Wake wake : wakes)
        {
            out.add(wake.contact + " m=" + ((wake.payload == null) ? "no preview" : wake.payload.mention));
        }
        Collections.sort(out);
        return out;
    }

    private static List<String> contactsOf(final List<Wake> wakes)
    {
        final List<String> out = new ArrayList<>();
        for (final Wake wake : wakes)
        {
            out.add(wake.contact);
        }
        Collections.sort(out);
        return out;
    }

    /**
     * The device rule 7 reads: the group's privacy, Visible off, the time this device first ran with the rule and the
     * first sight of each member as the test sets them, the rest as the app reads it.
     */
    private GroupFileHolderServe.Device device()
    {
        return (GroupFileHolderServe.Device) Proxy.newProxyInstance(
                GroupFileHolderServe.Device.class.getClassLoader(), new Class<?>[]{GroupFileHolderServe.Device.class},
                (proxy, method, args) -> {
                    switch (method.getName())
                    {
                        case "privateGroup":
                            return privateGroup;
                        case "visible":
                            return false;
                        case "privateRuleSince":
                            return ruleSince;
                        case "firstSeenMs":
                            final Long seen = (args[1] == null) ? null : firstSights.get((String) args[1]);
                            return (seen == null) ? 0L : seen;
                        default:
                            try
                            {
                                return method.invoke(GroupFileHolderServe.APP, args);
                            }
                            catch (InvocationTargetException e)
                            {
                                throw e.getCause();
                            }
                    }
                });
    }

    /** A wake the relay was asked for: the contact of its address, and its preview as that contact's K opens it. */
    static final class Wake
    {
        final String contact;
        final PushPreviewPayload payload;

        Wake(final String contact, final PushPreviewPayload payload)
        {
            this.contact = contact;
            this.payload = payload;
        }
    }

    /**
     * Our relay and the world of WakeService for the test: the contacts it knows away, our node online, the push
     * service on, a 200 for every wake, and its loop one thread of the test's.
     */
    static final class Relay implements WakeService.World, WakeService.Loop, WakeService.Senders
    {
        private final ScheduledExecutorService loop = Executors.newSingleThreadScheduledExecutor(runnable -> {
            final Thread thread = new Thread(runnable, "caption-wake-relay");
            thread.setDaemon(true);
            return thread;
        });
        private final Map<String, String> addressOf = new ConcurrentHashMap<>();
        private final Map<String, String> contactOf = new ConcurrentHashMap<>();
        private final Map<String, byte[]> keyOf = new ConcurrentHashMap<>();
        private final List<Wake> wakes = new CopyOnWriteArrayList<>();

        void contact(final String contact, final String address, final byte[] key)
        {
            addressOf.put(contact, address);
            contactOf.put(address, contact);
            keyOf.put(contact, key);
        }

        void clear()
        {
            wakes.clear();
        }

        /** The wakes once there are {@code count}, 15 s at most, and 1.5 s longer for any that should not go. */
        List<Wake> awaitWakes(final int count) throws InterruptedException
        {
            final long until = System.currentTimeMillis() + 15_000L;
            while ((wakes.size() < count) && (System.currentTimeMillis() < until))
            {
                Thread.sleep(20L);
            }
            Thread.sleep(1_500L);
            return new ArrayList<>(wakes);
        }

        void stop()
        {
            loop.shutdownNow();
        }

        @Override
        public List<WakeService.Fact> facts(final Set<String> keys)
        {
            final List<WakeService.Fact> out = new ArrayList<>();
            for (final String key : keys)
            {
                final String address = addressOf.get(key);
                if (address != null)
                {
                    out.add(new WakeService.Fact(key, false, 0L, address));
                }
            }
            return out;
        }

        @Override
        public boolean nodeOnline()
        {
            return true;
        }

        @Override
        public boolean pushOn()
        {
            return true;
        }

        @Override
        public PushPreviewSender.Preview textPreview(final String key, final long sentMs)
        {
            return null;
        }

        @Override
        public PushPreviewSender.Preview callPreview(final String key, final String callEventId)
        {
            return null;
        }

        @Override
        public int send(final String address, final PushPreviewSender.Preview preview)
        {
            final String contact = contactOf.get(address);
            final byte[] key = (contact == null) ? null : keyOf.get(contact);
            wakes.add(new Wake(contact, ((key == null) || (preview == null)) ? null : PushPreviewPayload.parse(
                    PushPreviewCrypto.open(key, preview.sealed))));
            return 200;
        }

        @Override
        public long now()
        {
            return System.currentTimeMillis();
        }

        @Override
        public void log(final String line)
        {
        }

        @Override
        public void post(final Runnable task)
        {
            loop.execute(task);
        }

        @Override
        public void postAt(final long atMs, final Runnable task)
        {
            loop.schedule(task, Math.max(0L, atMs - now()), TimeUnit.MILLISECONDS);
        }

        @Override
        public void submit(final Runnable task)
        {
            loop.execute(task);
        }
    }
}
