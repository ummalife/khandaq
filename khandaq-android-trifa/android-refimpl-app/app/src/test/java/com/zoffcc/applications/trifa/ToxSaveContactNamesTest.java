package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

import static com.zoffcc.applications.trifa.ToxSaveSummaryTest.friend;
import static com.zoffcc.applications.trifa.ToxSaveSummaryTest.friends;
import static com.zoffcc.applications.trifa.ToxSaveSummaryTest.nospamKeys;
import static com.zoffcc.applications.trifa.ToxSaveSummaryTest.save;
import static com.zoffcc.applications.trifa.ToxSaveSummaryTest.section;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 4.7): the names a plain profile file keeps of its contacts, read as toxcore
 * reads them when it loads the file (friends_list_load and friend_load in Messenger.c): by the public key of each who
 * answered (status 3 or more), a name of 1 to 128 bytes of UTF-8; nothing at all, and never an exception, from bytes
 * that are no whole such file. A restore of a version 2 backup writes them into the contacts' rows, so that the list
 * names them before the profile has started.
 */
public class ToxSaveContactNamesTest
{
    private static final String OWN_KEY = "872F45C1BAF8AC12C854003E6420C7459339056FF6E40E5BAD8B123AC397E117";
    private static final String NOSPAM = "B66A6A0E";
    private static final String KEY_ONE = "A1".repeat(32);
    private static final String KEY_TWO = "B2".repeat(32);
    private static final String KEY_ADDED = "C3".repeat(32);
    private static final String KEY_SENT = "D4".repeat(32);
    private static final String KEY_LONGEST = "E5".repeat(32);
    private static final String KEY_TOO_LONG = "F6".repeat(32);
    private static final String KEY_EMPTY = "07".repeat(32);
    private static final String KEY_BROKEN = "18".repeat(32);
    /** "Name" in Arabic script, written as escapes: two bytes of UTF-8 each. */
    private static final String LABEL_ARABIC = "\u0627\u0633\u0645";
    /** The toxcore fixture save_compatibility_test reads: one contact, a request of ours that waits (status 1). */
    private static final String TOXCORE_SAVE = "../../../khandaq-desktop/buildscripts/toxcore/auto_tests/data/save.tox";

    @Test
    public void the_names_of_those_who_answered_by_their_key()
    {
        final byte[] file = save(nospamKeys(OWN_KEY, NOSPAM),
                                 friends(named(3, KEY_ONE, "Contact one"),
                                         named(1, KEY_ADDED, "Request one"),
                                         named(4, KEY_TWO, LABEL_ARABIC),
                                         named(2, KEY_SENT, "Request two")),
                                 section(4, "Own label".getBytes(StandardCharsets.UTF_8)),
                                 section(255, new byte[0]));
        final Map<String, String> expected = new LinkedHashMap<>();
        expected.put(KEY_ONE, "Contact one");
        // Status 4 is what toxcore once saved for a contact online; it loads it as one who answered.
        expected.put(KEY_TWO, LABEL_ARABIC);
        // A request of ours that waits (1, 2) keeps the words of the request where a name stands, and toxcore no name.
        assertEquals(expected, ToxSaveSummary.contactNames(file));
        // What the file says otherwise reads as before.
        assertEquals("Own label", ToxSaveSummary.read(file).name);
        assertEquals(2, ToxSaveSummary.contactsSeen(file).size());
    }

    /** setfriendname in Messenger.c takes 1 to MAX_NAME_LENGTH (128) bytes; any other length leaves a contact none. */
    @Test
    public void a_name_toxcore_would_not_take_is_none()
    {
        final byte[] longest = new byte[128];
        Arrays.fill(longest, (byte) 'x');
        final byte[] tooLong = withNameLength(named(3, KEY_TOO_LONG, "Label"), 129);
        final byte[] huge = withNameLength(named(3, KEY_BROKEN, "Label"), 0xffff);
        final byte[] broken = named(3, KEY_BROKEN, "Label");
        broken[1060] = (byte) 0xc3;
        final byte[] file = save(nospamKeys(OWN_KEY, NOSPAM),
                                 friends(named(3, KEY_LONGEST, longest), tooLong, named(3, KEY_EMPTY, ""), huge),
                                 section(255, new byte[0]));
        assertEquals(Collections.singletonMap(KEY_LONGEST, new String(longest, StandardCharsets.US_ASCII)),
                     ToxSaveSummary.contactNames(file));
        // Bytes that are no UTF-8 (a lead byte with no byte to follow it) name nobody.
        assertEquals(Collections.emptyMap(),
                     ToxSaveSummary.contactNames(save(friends(broken), section(255, new byte[0]))));
    }

    @Test
    public void what_is_no_whole_plain_profile_file_gives_no_names_and_never_an_exception()
    {
        assertEquals(Collections.emptyMap(), ToxSaveSummary.contactNames(null));
        assertEquals(Collections.emptyMap(), ToxSaveSummary.contactNames(new byte[0]));
        // An encrypted profile file.
        assertEquals(Collections.emptyMap(),
                     ToxSaveSummary.contactNames("toxEsave and more bytes".getBytes(StandardCharsets.US_ASCII)));
        final byte[] whole = save(nospamKeys(OWN_KEY, NOSPAM), friends(named(3, KEY_ONE, "Contact one")),
                                  section(255, new byte[0]));
        assertEquals(Collections.singletonMap(KEY_ONE, "Contact one"), ToxSaveSummary.contactNames(whole));
        // Cut anywhere, even before the end section only: toxcore always writes that section last.
        for (int length = 0; length < whole.length; length++)
        {
            assertEquals("cut at " + length, Collections.emptyMap(),
                         ToxSaveSummary.contactNames(Arrays.copyOf(whole, length)));
        }
        // A section cookie garbled.
        final byte[] garbled = whole.clone();
        garbled[8 + 8 + 68 + 6] = 0x00;
        assertEquals(Collections.emptyMap(), ToxSaveSummary.contactNames(garbled));
        // A section of the contacts that is no whole number of records: friends_list_load refuses the whole file.
        final byte[] record = named(3, KEY_ONE, "Contact one");
        assertEquals(Collections.emptyMap(),
                     ToxSaveSummary.contactNames(save(section(3, Arrays.copyOf(record, record.length + 1)),
                                                      section(255, new byte[0]))));
        // Bytes at random after the header of a plain file, the same every run.
        final Random random = new Random(20261231L);
        for (int round = 0; round < 300; round++)
        {
            final byte[] noise = new byte[random.nextInt(3 * 2216)];
            random.nextBytes(noise);
            final byte[] file = save(noise);
            assertEquals("noise " + round, Collections.emptyMap(), ToxSaveSummary.contactNames(file));
        }
    }

    /**
     * A record changed inside, its size and place in the file kept, still names one contact by the rules: whatever
     * changed, no name is longer than 128 bytes and nobody is named who had not answered.
     */
    @Test
    public void a_record_damaged_inside_names_nobody_longer_than_toxcore_takes()
    {
        final Random random = new Random(31122026L);
        for (int round = 0; round < 300; round++)
        {
            final byte[] record = named(3, KEY_ONE, "Contact one");
            for (int i = 0; i < 16; i++)
            {
                record[random.nextInt(record.length)] = (byte) random.nextInt(256);
            }
            final Map<String, String> names = ToxSaveSummary.contactNames(save(friends(record),
                                                                               section(255, new byte[0])));
            assertTrue("round " + round, names.size() <= 1);
            for (final Map.Entry<String, String> name : names.entrySet())
            {
                assertTrue("round " + round, (record[0] & 0xff) >= 3);
                assertTrue("round " + round, name.getKey().matches("[0-9A-F]{64}"));
                final int bytes = name.getValue().getBytes(StandardCharsets.UTF_8).length;
                assertTrue("round " + round + ": " + bytes, bytes >= 1 && bytes <= 128);
            }
        }
    }

    /**
     * toxcore's own file (auto_tests/data/save.tox): its one contact is a request of ours that waits, so no name; the
     * same record as one who answered, with a name, is named by its key.
     */
    @Test
    public void the_file_toxcore_wrote_names_its_contact_once_they_answered() throws IOException
    {
        final File fixture = new File(TOXCORE_SAVE);
        assertTrue("read from the repository: " + fixture.getAbsolutePath(), fixture.isFile());
        final byte[] file = Files.readAllBytes(fixture.toPath());
        assertNotNull(ToxSaveSummary.read(file));
        assertEquals(Collections.emptyMap(), ToxSaveSummary.contactNames(file));

        final int friendsAt = sectionData(file, 3);
        assertEquals(1, file[friendsAt]);
        final StringBuilder key = new StringBuilder();
        for (int i = 1; i <= 32; i++)
        {
            key.append(String.format(Locale.ROOT, "%02X", file[friendsAt + i] & 0xff));
        }
        final byte[] answered = file.clone();
        answered[friendsAt] = 3;
        final byte[] label = "Contact one".getBytes(StandardCharsets.UTF_8);
        System.arraycopy(label, 0, answered, friendsAt + 1060, label.length);
        answered[friendsAt + 1188] = 0;
        answered[friendsAt + 1189] = (byte) label.length;
        assertEquals(Collections.singletonMap(key.toString(), "Contact one"), ToxSaveSummary.contactNames(answered));
    }

    // ---- records the way toxcore writes them ----

    /** One record (ToxSaveSummaryTest.friend) with {@code name} in its name field and its length, big-endian. */
    static byte[] named(final int status, final String publicKeyHex, final String name)
    {
        return named(status, publicKeyHex, name.getBytes(StandardCharsets.UTF_8));
    }

    static byte[] named(final int status, final String publicKeyHex, final byte[] name)
    {
        final byte[] record = friend(status, publicKeyHex, 0L);
        Arrays.fill(record, 1060, 1060 + 128, (byte) 0);
        System.arraycopy(name, 0, record, 1060, name.length);
        return withNameLength(record, name.length);
    }

    private static byte[] withNameLength(final byte[] record, final int length)
    {
        record[1188] = (byte) (length >> 8);
        record[1189] = (byte) length;
        return record;
    }

    /** Where the data of the first section of {@code type} starts in a plain profile file. */
    private static int sectionData(final byte[] file, final int type)
    {
        int at = 8;
        while (at + 8 <= file.length)
        {
            final int length = (file[at] & 0xff) | ((file[at + 1] & 0xff) << 8) | ((file[at + 2] & 0xff) << 16)
                               | ((file[at + 3] & 0xff) << 24);
            if (((file[at + 4] & 0xff) | ((file[at + 5] & 0xff) << 8)) == type)
            {
                return at + 8;
            }
            at += 8 + length;
        }
        throw new AssertionError("no section of type " + type);
    }
}
