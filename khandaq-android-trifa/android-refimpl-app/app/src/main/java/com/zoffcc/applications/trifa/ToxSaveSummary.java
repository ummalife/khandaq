package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * KHANDAQ (redesign stage 4, E20): what a plain Tox profile file says about itself before it is moved
 * in, so the person sees the name and the ID first. It reads the sections toxcore writes (state.c,
 * Messenger.c): the file starts with a zero word and the global cookie; each section is its length, its
 * type and the section cookie, little-endian. The NoSpam and keys section gives the ID, the name
 * section the name. Nothing is changed: the file is copied into place as it is.
 *
 * <p>KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.9, rule 3): the section of the contacts says who they are and when
 * the file last saw each, read at the first open of a profile that came from a file ({@link #contactsSeen}).
 */
final class ToxSaveSummary
{
    static final int ID_HEX_LENGTH = 76;

    private static final int COOKIE_GLOBAL = 0x15ed1b1f;
    private static final int COOKIE_SECTION = 0x01ce;
    private static final int TYPE_NOSPAM_KEYS = 1;
    private static final int TYPE_FRIENDS = 3;
    private static final int TYPE_NAME = 4;
    private static final int TYPE_END = 255;
    private static final int PUBLIC_KEY_SIZE = 32;
    private static final int NOSPAM_SIZE = 4;
    private static final int NOSPAM_KEYS_SIZE = NOSPAM_SIZE + 2 * PUBLIC_KEY_SIZE;
    private static final int HEADER_SIZE = 8;
    /** A name longer than toxcore takes is not a name toxcore wrote. */
    private static final int MAX_NAME_BYTES = 128;
    /**
     * One contact in the section of the contacts, struct Saved_Friend as friends_list_save in Messenger.c writes it:
     * its status (1 byte), its key (32), the words of a request (1024), a byte of padding and their length (2), the
     * name (128) and its length (2), the status message (1007), a byte of padding and its length (2), the user status
     * (1), 3 bytes of padding, the nospam of a request (4), and last_seen_time (8), big-endian, in seconds.
     */
    private static final int FRIEND_SIZE = 2216;
    private static final int FRIEND_KEY_AT = 1;
    private static final int FRIEND_NAME_AT = 1060;
    private static final int FRIEND_NAME_LENGTH_AT = 1188;
    private static final int FRIEND_LAST_SEEN_AT = 2208;
    /** FRIEND_CONFIRMED: they answered; toxcore saves one online as one too. 1 and 2 are requests of ours that wait. */
    private static final int FRIEND_CONFIRMED = 3;
    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    /** The name the profile carries; empty when it has none. */
    final String name;
    /** The 76 hex digits of the ID, upper case: the public key, the antispam and the check. */
    final String toxId;

    private ToxSaveSummary(final String name, final String toxId)
    {
        this.name = name;
        this.toxId = toxId;
    }

    /** The name and the ID of a plain profile file, or null when the bytes are no such file. */
    @Nullable
    static ToxSaveSummary read(@Nullable final byte[] data)
    {
        final List<int[]> sections = sections(data, false);
        if (sections == null)
        {
            return null;
        }
        String name = "";
        String toxId = null;
        for (final int[] section : sections)
        {
            final int type = section[0];
            final int at = section[1];
            final int size = section[2];
            if (type == TYPE_NOSPAM_KEYS)
            {
                if (size != NOSPAM_KEYS_SIZE)
                {
                    return null;
                }
                toxId = address(data, at);
            }
            else if (type == TYPE_NAME && size <= MAX_NAME_BYTES)
            {
                name = new String(data, at, size, StandardCharsets.UTF_8).trim();
            }
        }
        return toxId == null ? null : new ToxSaveSummary(name, toxId);
    }

    /**
     * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.9, rule 3): the contacts of a plain profile file by their public
     * key, 64 hexadecimal digits in upper case, each with when the file last saw them, in milliseconds, 0 when it kept
     * no time; null when the bytes are no such file. Only those who answered: a request of ours that waits (status 1
     * or 2) toxcore sends again as it loads the file, and it stays one.
     */
    @Nullable
    static Map<String, Long> contactsSeen(@Nullable final byte[] data)
    {
        final List<int[]> sections = sections(data, false);
        if (sections == null)
        {
            return null;
        }
        final Map<String, Long> seen = new LinkedHashMap<>();
        for (final int[] section : sections)
        {
            if (section[0] != TYPE_FRIENDS)
            {
                continue;
            }
            if (section[2] % FRIEND_SIZE != 0)
            {
                // friends_list_load refuses it, and with it the whole file.
                return null;
            }
            for (int at = section[1]; at < section[1] + section[2]; at += FRIEND_SIZE)
            {
                if ((data[at] & 0xff) < FRIEND_CONFIRMED)
                {
                    continue;
                }
                final long seconds = readLongBigEndian(data, at + FRIEND_LAST_SEEN_AT);
                seen.put(hex(data, at + FRIEND_KEY_AT, PUBLIC_KEY_SIZE),
                         seconds > 0L && seconds <= Long.MAX_VALUE / 1000L ? seconds * 1000L : 0L);
            }
        }
        return Collections.unmodifiableMap(seen);
    }

    /**
     * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 4.7): the names a plain profile file keeps of its contacts, by their
     * public key, 64 hexadecimal digits in upper case, as toxcore gives them once it has loaded the file (friend_load
     * in Messenger.c): only those who answered (status 3 or more: a request of ours that waits keeps the words of the
     * request where a name stands), a name of 1 to 128 bytes of UTF-8, from the first record of a key. Empty, and never
     * an exception, for bytes that are no whole such file: a section garbled or cut, no end section (toxcore always
     * writes it last), or a section of the contacts that is no whole number of records.
     */
    static Map<String, String> contactNames(@Nullable final byte[] data)
    {
        final List<int[]> sections = sections(data, true);
        if (sections == null)
        {
            return Collections.emptyMap();
        }
        final Map<String, String> names = new LinkedHashMap<>();
        final Set<String> keys = new HashSet<>();
        for (final int[] section : sections)
        {
            if (section[0] != TYPE_FRIENDS)
            {
                continue;
            }
            if (section[2] % FRIEND_SIZE != 0)
            {
                // friends_list_load refuses it, and with it the whole file.
                return Collections.emptyMap();
            }
            for (int at = section[1]; at < section[1] + section[2]; at += FRIEND_SIZE)
            {
                final int status = data[at] & 0xff;
                final String key = hex(data, at + FRIEND_KEY_AT, PUBLIC_KEY_SIZE);
                // A record of status 0 toxcore passes over; it takes a key once, and refuses a second record of it.
                if (status == 0 || !keys.add(key) || status < FRIEND_CONFIRMED)
                {
                    continue;
                }
                final int length = readShortBigEndian(data, at + FRIEND_NAME_LENGTH_AT);
                if (length < 1 || length > MAX_NAME_BYTES)
                {
                    // setfriendname takes no other length.
                    continue;
                }
                final String name = utf8(data, at + FRIEND_NAME_AT, length);
                if (name != null)
                {
                    names.put(key, name);
                }
            }
        }
        return Collections.unmodifiableMap(names);
    }

    /**
     * Where each section of a plain profile file stands, as {type, offset of its data, size}, in their order up to the
     * end section; null when the bytes are no such file: no zero word and global cookie first, or a section garbled or
     * cut. {@code whole}: also null when the end section never came, as in a file cut between two sections.
     */
    @Nullable
    private static List<int[]> sections(@Nullable final byte[] data, final boolean whole)
    {
        if (data == null || data.length < HEADER_SIZE || readInt(data, 0) != 0 || readInt(data, 4) != COOKIE_GLOBAL)
        {
            return null;
        }
        final List<int[]> sections = new ArrayList<>();
        int at = HEADER_SIZE;
        while (data.length - at >= 8)
        {
            final long length = readInt(data, at) & 0xffffffffL;
            final int type = readShort(data, at + 4);
            final int cookie = readShort(data, at + 6);
            at += 8;
            if (cookie != COOKIE_SECTION || length > data.length - at)
            {
                // A garbled or cut section: the file is not one toxcore would load.
                return null;
            }
            if (type == TYPE_END)
            {
                return sections;
            }
            sections.add(new int[]{type, at, (int) length});
            at += (int) length;
        }
        return whole ? null : sections;
    }

    /**
     * The ID as toxcore's getaddress builds it: the public key, the antispam in the byte order it is
     * stored, then the check, two bytes of an XOR over the first 36.
     */
    private static String address(final byte[] data, final int section)
    {
        final byte[] address = new byte[PUBLIC_KEY_SIZE + NOSPAM_SIZE + 2];
        System.arraycopy(data, section + NOSPAM_SIZE, address, 0, PUBLIC_KEY_SIZE);
        System.arraycopy(data, section, address, PUBLIC_KEY_SIZE, NOSPAM_SIZE);
        for (int i = 0; i < PUBLIC_KEY_SIZE + NOSPAM_SIZE; i++)
        {
            address[PUBLIC_KEY_SIZE + NOSPAM_SIZE + (i % 2)] ^= address[i];
        }
        final StringBuilder hex = new StringBuilder(ID_HEX_LENGTH);
        for (final byte b : address)
        {
            hex.append(String.format(Locale.ROOT, "%02X", b & 0xff));
        }
        return hex.toString();
    }

    private static int readInt(final byte[] data, final int at)
    {
        return (data[at] & 0xff) | ((data[at + 1] & 0xff) << 8) | ((data[at + 2] & 0xff) << 16)
               | ((data[at + 3] & 0xff) << 24);
    }

    private static int readShort(final byte[] data, final int at)
    {
        return (data[at] & 0xff) | ((data[at + 1] & 0xff) << 8);
    }

    private static int readShortBigEndian(final byte[] data, final int at)
    {
        return ((data[at] & 0xff) << 8) | (data[at + 1] & 0xff);
    }

    /** The bytes as UTF-8, or null when they are no UTF-8. */
    @Nullable
    private static String utf8(final byte[] data, final int at, final int length)
    {
        try
        {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(data, at, length))
                    .toString();
        }
        catch (CharacterCodingException e)
        {
            return null;
        }
    }

    private static long readLongBigEndian(final byte[] data, final int at)
    {
        long value = 0L;
        for (int i = 0; i < 8; i++)
        {
            value = (value << 8) | (data[at + i] & 0xffL);
        }
        return value;
    }

    private static String hex(final byte[] data, final int at, final int size)
    {
        final char[] out = new char[2 * size];
        for (int i = 0; i < size; i++)
        {
            out[2 * i] = HEX[(data[at + i] >> 4) & 0x0f];
            out[2 * i + 1] = HEX[data[at + i] & 0x0f];
        }
        return new String(out);
    }
}
