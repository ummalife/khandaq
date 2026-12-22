package com.zoffcc.applications.trifa;

import java.util.Arrays;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md sections 6 and 12): who sees that we are online, a setting of the
 * profile, and the two packets that ask for it. Tox shows our connection to every contact and to every member of our
 * groups whatever a setting says, so this one asks the other Khandaq apps not to show it: My contacts asks the members
 * of groups, Nobody asks contacts and members, Everyone asks nobody.
 * <pre>
 *   to a contact   A3 | 4B 51 ("KQ") | 01 | flags              5 bytes, the friend custom lossless packet 163
 *   to a group     66 77 88 11 34 35 | 01 | 72 | flags         9 bytes, an NGC custom packet, lossless
 * </pre>
 * Bit 0 of the flags: do not show that I am online. The other bits go as 0 and are ignored as they come. Another
 * length, mark, version or id is dropped (section 12.3).
 *
 * <p>OnlineAsks keeps the setting and what the others asked, OnlineAskSender sends the packets, AirPresence says what
 * shows of somebody who asked. Pure Java, no Android runtime; tested with tools/presence/presence_vectors.json.
 */
enum OnlineSeenBy
{
    EVERYONE("everyone"),
    /** My contacts: the members of groups are asked. */
    CONTACTS("contacts"),
    NOBODY("nobody");

    /** The id of the packet to a contact, free in every client before it. */
    static final int PKT_CONTACT = 163;
    /** The id of the packet to a group. */
    static final byte PKT_MEMBER = 0x72;
    /** The key of the setting in the section "profile" of a backup (docs/PROFILE-BACKUP.md 4.3). */
    static final String BACKUP_KEY = "onlineSeenBy";
    private static final int DO_NOT_SHOW = 0x01;
    private static final byte[] CONTACT_HEADER = {(byte) PKT_CONTACT, 0x4B, 0x51, 0x01};
    private static final byte[] MEMBER_HEADER = {0x66, 0x77, (byte) 0x88, 0x11, 0x34, 0x35, 0x01, PKT_MEMBER};

    /** The value the profile and its backup keep. */
    final String value;

    OnlineSeenBy(final String value)
    {
        this.value = value;
    }

    /** The setting kept as {@code value}; Everyone for anything else, text or not. */
    @NonNull
    static OnlineSeenBy of(@Nullable final Object value)
    {
        for (final OnlineSeenBy one : values())
        {
            if (one.value.equals(value))
            {
                return one;
            }
        }
        return EVERYONE;
    }

    /** Whether contacts are asked not to show that we are online. */
    boolean asksContacts()
    {
        return this == NOBODY;
    }

    /** Whether the members of groups are. */
    boolean asksMembers()
    {
        return this != EVERYONE;
    }

    // ---- what goes ----

    /** The packet to a contact under this setting. */
    byte[] contactPacket()
    {
        return packet(CONTACT_HEADER, asksContacts());
    }

    /** The packet to a member, or to a whole group, under this setting. */
    byte[] memberPacket()
    {
        return packet(MEMBER_HEADER, asksMembers());
    }

    private static byte[] packet(final byte[] header, final boolean asks)
    {
        final byte[] packet = Arrays.copyOf(header, header.length + 1);
        packet[header.length] = (byte) (asks ? DO_NOT_SHOW : 0);
        return packet;
    }

    // ---- what comes ----

    /** Whether the contact who sent this packet asks not to be shown online; null for a packet that is dropped. */
    @Nullable
    static Boolean readContact(@Nullable final byte[] data, final long length)
    {
        return read(CONTACT_HEADER, data, length);
    }

    /** The same of a member of a group. */
    @Nullable
    static Boolean readMember(@Nullable final byte[] data, final long length)
    {
        return read(MEMBER_HEADER, data, length);
    }

    @Nullable
    private static Boolean read(final byte[] header, @Nullable final byte[] data, final long length)
    {
        if (data == null || length != header.length + 1 || data.length < length)
        {
            return null;
        }
        for (int i = 0; i < header.length; i++)
        {
            if (data[i] != header[i])
            {
                return null;
            }
        }
        return (data[header.length] & DO_NOT_SHOW) != 0;
    }
}
