package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

/**
 * The name and the ID of a plain profile file before it is moved in (redesign stage 4, E20). The ID is
 * checked against a real one: the demo contact's, whose key and antispam give its published check.
 */
public class ToxSaveSummaryTest
{
    private static final String DEMO_KEY = "872F45C1BAF8AC12C854003E6420C7459339056FF6E40E5BAD8B123AC397E117";
    private static final String DEMO_ID = DEMO_KEY + "B66A6A0E90B7";
    private static final int COOKIE = 0x01ce;

    @Test
    public void reads_the_id_and_the_name()
    {
        final ToxSaveSummary summary = ToxSaveSummary.read(save(nospamKeys(DEMO_KEY, "B66A6A0E"),
                                                                section(4, "Khandaq Demo".getBytes(StandardCharsets.UTF_8)),
                                                                section(255, new byte[0])));
        assertNotNull(summary);
        assertEquals(DEMO_ID, summary.toxId);
        assertEquals("Khandaq Demo", summary.name);
    }

    @Test
    public void a_name_in_any_script_and_no_name_at_all()
    {
        final ToxSaveSummary arabic = ToxSaveSummary.read(save(section(4, " بلال ".getBytes(StandardCharsets.UTF_8)),
                                                               nospamKeys(DEMO_KEY, "B66A6A0E")));
        assertNotNull(arabic);
        assertEquals("بلال", arabic.name);
        assertEquals(DEMO_ID, arabic.toxId);

        final ToxSaveSummary nameless = ToxSaveSummary.read(save(nospamKeys(DEMO_KEY, "B66A6A0E")));
        assertNotNull(nameless);
        assertEquals("", nameless.name);
    }

    @Test
    public void what_is_not_a_plain_profile_file_gives_nothing()
    {
        assertNull(ToxSaveSummary.read(null));
        assertNull(ToxSaveSummary.read(new byte[0]));
        assertNull(ToxSaveSummary.read("toxEsave and more bytes".getBytes(StandardCharsets.US_ASCII)));
        // The header alone, with no keys.
        assertNull(ToxSaveSummary.read(save(section(4, "Name".getBytes(StandardCharsets.UTF_8)))));
        // A section longer than what is left of the file.
        final byte[] whole = save(nospamKeys(DEMO_KEY, "B66A6A0E"));
        final byte[] cut = new byte[whole.length - 10];
        System.arraycopy(whole, 0, cut, 0, cut.length);
        assertNull(ToxSaveSummary.read(cut));
        // A keys section of the wrong size.
        assertNull(ToxSaveSummary.read(save(section(1, new byte[40]))));
    }

    @Test
    public void a_garbled_section_cookie_gives_nothing()
    {
        final byte[] bytes = save(nospamKeys(DEMO_KEY, "B66A6A0E"));
        bytes[8 + 6] = 0x00;
        assertNull(ToxSaveSummary.read(bytes));
    }

    // ---- the contacts a file brings (PRS-02, docs/DESIGN-online-badge.md 12.9, rule 3) ----

    private static final String CONTACT_SEEN = "A1".repeat(32);
    private static final String CONTACT_NEVER_SEEN = "B2".repeat(32);
    private static final String REQUEST_ADDED = "C3".repeat(32);
    private static final String REQUEST_SENT = "D4".repeat(32);
    /** 0x6553F100: no two of its bytes alike, so a time read in the wrong order or at the wrong place is another. */
    private static final long SEEN_SECONDS = 1_700_000_000L;

    @Test
    public void the_contacts_of_a_file_with_the_time_it_last_saw_each()
    {
        final byte[] file = save(nospamKeys(DEMO_KEY, "B66A6A0E"),
                                 friends(friend(3, CONTACT_SEEN, SEEN_SECONDS),
                                         friend(1, REQUEST_ADDED, 0L),
                                         friend(3, CONTACT_NEVER_SEEN, 0L),
                                         friend(2, REQUEST_SENT, SEEN_SECONDS)),
                                 section(4, "Name".getBytes(StandardCharsets.UTF_8)),
                                 section(255, new byte[0]));
        final Map<String, Long> expected = new LinkedHashMap<>();
        expected.put(CONTACT_SEEN, SEEN_SECONDS * 1000L);
        // Added by accepting their request and not seen since: toxcore saved no time.
        expected.put(CONTACT_NEVER_SEEN, 0L);
        // Our requests that wait (status 1 and 2) are no contacts yet: toxcore sends them again as it loads the file.
        assertEquals(expected, ToxSaveSummary.contactsSeen(file));
        // What a summary says stays as it was.
        assertEquals(DEMO_ID, ToxSaveSummary.read(file).toxId);
    }

    @Test
    public void a_file_without_contacts_has_none_and_what_is_no_plain_file_gives_nothing()
    {
        assertEquals(Collections.emptyMap(), ToxSaveSummary.contactsSeen(save(nospamKeys(DEMO_KEY, "B66A6A0E"))));
        assertEquals(Collections.emptyMap(), ToxSaveSummary.contactsSeen(save(nospamKeys(DEMO_KEY, "B66A6A0E"),
                                                                              friends())));
        assertNull(ToxSaveSummary.contactsSeen(null));
        assertNull(ToxSaveSummary.contactsSeen(new byte[0]));
        assertNull(ToxSaveSummary.contactsSeen("toxEsave and more bytes".getBytes(StandardCharsets.US_ASCII)));
        // A record cut short: toxcore loads no such file.
        final byte[] record = friend(3, CONTACT_SEEN, SEEN_SECONDS);
        assertNull(ToxSaveSummary.contactsSeen(save(nospamKeys(DEMO_KEY, "B66A6A0E"),
                                                    section(3, Arrays.copyOf(record, record.length - 1)))));
        // A file cut inside its contacts.
        final byte[] whole = save(nospamKeys(DEMO_KEY, "B66A6A0E"), friends(record));
        assertNull(ToxSaveSummary.contactsSeen(Arrays.copyOf(whole, whole.length - 10)));
        // A garbled cookie.
        final byte[] garbled = save(nospamKeys(DEMO_KEY, "B66A6A0E"), friends(record));
        garbled[8 + 8 + 68 + 6] = 0x00;
        assertNull(ToxSaveSummary.contactsSeen(garbled));
    }

    @Test
    public void a_time_past_what_milliseconds_can_hold_is_no_time()
    {
        final Map<String, Long> seen = ToxSaveSummary.contactsSeen(save(friends(friend(3, CONTACT_SEEN, -1L),
                                                                                 friend(3, CONTACT_NEVER_SEEN,
                                                                                        Long.MAX_VALUE / 999L))));
        assertEquals(Long.valueOf(0L), seen.get(CONTACT_SEEN));
        assertEquals(Long.valueOf(0L), seen.get(CONTACT_NEVER_SEEN));
    }

    // ---- building files the way toxcore writes them ----

    static byte[] save(final byte[]... sections)
    {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeInt(out, 0);
        writeInt(out, 0x15ed1b1f);
        for (final byte[] section : sections)
        {
            out.write(section, 0, section.length);
        }
        return out.toByteArray();
    }

    static byte[] nospamKeys(final String publicKeyHex, final String nospamHex)
    {
        final byte[] data = new byte[68];
        final byte[] nospam = hex(nospamHex);
        System.arraycopy(nospam, 0, data, 0, 4);
        System.arraycopy(hex(publicKeyHex), 0, data, 4, 32);
        // The secret key stays zero: it plays no part in the ID.
        return section(1, data);
    }

    /** The section of the contacts (type 3): their records one after the other. */
    static byte[] friends(final byte[]... records)
    {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (final byte[] record : records)
        {
            out.write(record, 0, record.length);
        }
        return section(3, out.toByteArray());
    }

    /**
     * One record as friends_list_save in Messenger.c writes it (struct Saved_Friend, 2216 bytes): the status, the key,
     * the words of a request (1024) and their length, the name (128) and its length, the status message (1007) and its
     * length, the user status, the nospam of a request, and last_seen_time, 8 bytes big-endian. Every field is filled,
     * so that a time read at the wrong place reads one of them.
     */
    static byte[] friend(final int status, final String publicKeyHex, final long lastSeenSeconds)
    {
        final byte[] record = new byte[2216];
        record[0] = (byte) status;
        System.arraycopy(hex(publicKeyHex), 0, record, 1, 32);
        Arrays.fill(record, 33, 33 + 64, (byte) 0x41);
        record[1059] = 64;
        Arrays.fill(record, 1060, 1060 + 12, (byte) 0x42);
        record[1189] = 12;
        Arrays.fill(record, 1190, 2197, (byte) 0x43);
        record[2198] = (byte) 0x03;
        record[2199] = (byte) 0xef;
        record[2200] = 1;
        Arrays.fill(record, 2204, 2208, (byte) 0x9c);
        for (int i = 0; i < 8; i++)
        {
            record[2208 + i] = (byte) (lastSeenSeconds >>> (56 - 8 * i));
        }
        return record;
    }

    static byte[] section(final int type, final byte[] data)
    {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeInt(out, data.length);
        out.write(type & 0xff);
        out.write((type >> 8) & 0xff);
        out.write(COOKIE & 0xff);
        out.write((COOKIE >> 8) & 0xff);
        out.write(data, 0, data.length);
        return out.toByteArray();
    }

    private static void writeInt(final ByteArrayOutputStream out, final int value)
    {
        out.write(value & 0xff);
        out.write((value >> 8) & 0xff);
        out.write((value >> 16) & 0xff);
        out.write((value >> 24) & 0xff);
    }

    static byte[] hex(final String text)
    {
        final byte[] bytes = new byte[text.length() / 2];
        for (int i = 0; i < bytes.length; i++)
        {
            bytes[i] = (byte) Integer.parseInt(text.substring(2 * i, 2 * i + 2), 16);
        }
        return bytes;
    }
}
