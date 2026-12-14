package com.zoffcc.applications.trifa;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

/**
 * KHANDAQ (inbox #81): a member we traded IDs with through a group shows the photo of the contact they became, while
 * that contact is ours; any other member keeps their initials. The rows ask on the main thread, so the links of a group
 * are read once, off it, and kept until an exchange, a removed contact or a new photo makes them old.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AirMemberContactsTest
{
    private static final String GROUP = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String OTHER_GROUP = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210";
    private static final String MEMBER_B = "0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF";
    private static final String MEMBER_C = "89ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF01234567";
    private static final String MEMBER_D = "FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210";
    private static final String CONTACT_B = repeat("AB", 32);
    private static final String CONTACT_C = repeat("CD", 32);
    private static final String CONTACT_D = repeat("EF", 32);

    private static final ChatBubbleUiHelper.AvatarMeta PHOTO_B =
            new ChatBubbleUiHelper.AvatarMeta(true, "/avatars", "b.png", 100L);
    private static final ChatBubbleUiHelper.AvatarMeta NEW_PHOTO_B =
            new ChatBubbleUiHelper.AvatarMeta(true, "/avatars", "b.png", 200L);
    private static final ChatBubbleUiHelper.AvatarMeta NO_PHOTO =
            new ChatBubbleUiHelper.AvatarMeta(false, null, null, 0L);

    /** Group -> member -> contact, as the exchange keeps them. */
    private final Map<String, Map<String, String>> links = new HashMap<>();
    /** Our contacts and their photos now. */
    private final Map<String, ChatBubbleUiHelper.AvatarMeta> contacts = new HashMap<>();
    private final List<Runnable> reads = new ArrayList<>();
    private int linkReads;
    private int heard;
    private final Runnable listener = () -> heard++;
    /** Runs between the read of a group's links and the read of the photos: something made at that moment. */
    private Runnable duringRead = null;

    private AirMemberContacts.Source appSource;
    private Executor appReader;
    private Executor appMain;

    @Before
    public void useLinksOfItsOwn()
    {
        appSource = AirMemberContacts.SOURCE;
        appReader = AirMemberContacts.READER;
        appMain = AirMemberContacts.MAIN;
        AirMemberContacts.SOURCE = new AirMemberContacts.Source()
        {
            @Override
            public Map<String, String> linksOf(final String groupId)
            {
                linkReads++;
                final Map<String, String> group = links.get(groupId);
                final Map<String, String> read = group == null ? new HashMap<>() : new HashMap<>(group);
                final Runnable during = duringRead;
                duringRead = null;
                if (during != null)
                {
                    during.run();
                }
                return read;
            }

            @Override
            public ChatBubbleUiHelper.AvatarMeta photoOf(final String contactKey)
            {
                return contacts.get(contactKey);
            }
        };
        // The reads the main thread sends for wait until the test runs them; the screens hear at once.
        AirMemberContacts.READER = reads::add;
        AirMemberContacts.MAIN = Runnable::run;
        AirMemberContacts.forgetAll();
        AirMemberContacts.addListener(listener);
        heard = 0;
    }

    @After
    public void giveTheAppItsOwnBack()
    {
        AirMemberContacts.removeListener(listener);
        AirMemberContacts.forgetAll();
        AirMemberContacts.SOURCE = appSource;
        AirMemberContacts.READER = appReader;
        AirMemberContacts.MAIN = appMain;
    }

    private static String repeat(final String part, final int times)
    {
        final StringBuilder whole = new StringBuilder();
        for (int i = 0; i < times; i++)
        {
            whole.append(part);
        }
        return whole.toString();
    }

    private void link(final String groupId, final String member, final String contact)
    {
        links.computeIfAbsent(groupId, ignored -> new HashMap<>()).put(member, contact);
    }

    private void runReads()
    {
        final List<Runnable> now = new ArrayList<>(reads);
        reads.clear();
        for (final Runnable read : now)
        {
            read.run();
        }
    }

    @Test
    public void a_member_we_traded_ids_with_shows_the_contacts_photo_and_others_their_initials()
    {
        link(GROUP, MEMBER_B, CONTACT_B);
        link(GROUP, MEMBER_C, CONTACT_C);
        contacts.put(CONTACT_B, PHOTO_B);
        // A contact without a photo: their member keeps the initials too.
        contacts.put(CONTACT_C, NO_PHOTO);

        // The first ask of a group sends for its links and does not wait for them: the initials, for now.
        assertNull(AirMemberContacts.photoOf(GROUP, MEMBER_B));
        assertNull(AirMemberContacts.photoOf(GROUP, MEMBER_C));
        assertEquals("one read for the group, however many rows ask", 1, reads.size());
        runReads();
        assertEquals("the screens draw again", 1, heard);

        assertSame(PHOTO_B, AirMemberContacts.photoOf(GROUP, MEMBER_B));
        assertSame(PHOTO_B, AirMemberContacts.photoOf(GROUP.toUpperCase(), MEMBER_B.toLowerCase()));
        assertNull(AirMemberContacts.photoOf(GROUP, MEMBER_C));
        // A member we never traded IDs with keeps their initials.
        assertNull(AirMemberContacts.photoOf(GROUP, MEMBER_D));
        assertEquals("row after row, nothing more is read", 1, linkReads);
        assertEquals(0, reads.size());

        // The same key in another group is another member: no contact there.
        assertNull(AirMemberContacts.photoOf(OTHER_GROUP, MEMBER_B));
        runReads();
        assertNull(AirMemberContacts.photoOf(OTHER_GROUP, MEMBER_B));
        assertEquals("nothing to show: nothing to draw again", 1, heard);
        assertNull(AirMemberContacts.photoOf(null, MEMBER_B));
        assertNull(AirMemberContacts.photoOf(GROUP, "not a key"));
        assertNull(AirMemberContacts.photoOf(GROUP, null));
    }

    @Test
    public void a_removed_contact_takes_the_member_back_to_initials()
    {
        link(GROUP, MEMBER_B, CONTACT_B);
        link(GROUP, MEMBER_D, CONTACT_D);
        link(OTHER_GROUP, MEMBER_C, CONTACT_C);
        contacts.put(CONTACT_B, PHOTO_B);
        contacts.put(CONTACT_C, PHOTO_B);
        // The link stays in the exchange's rows after its contact went: it shows nothing.
        assertNull(AirMemberContacts.photoOf(GROUP, MEMBER_D));
        AirMemberContacts.photoOf(OTHER_GROUP, MEMBER_C);
        runReads();
        assertSame(PHOTO_B, AirMemberContacts.photoOf(GROUP, MEMBER_B));
        assertNull(AirMemberContacts.photoOf(GROUP, MEMBER_D));
        assertEquals(2, heard);

        // HelperFriend.delete_friend: the groups with a member behind the contact are read again.
        contacts.remove(CONTACT_B);
        AirMemberContacts.forgetContact(CONTACT_B.toLowerCase());
        assertEquals(3, heard);
        assertNull(AirMemberContacts.photoOf(GROUP, MEMBER_B));
        runReads();
        assertNull(AirMemberContacts.photoOf(GROUP, MEMBER_B));
        assertEquals("nothing left to show there", 3, heard);
        // The other group keeps what it read: no read for it.
        final int before = linkReads;
        assertSame(PHOTO_B, AirMemberContacts.photoOf(OTHER_GROUP, MEMBER_C));
        assertEquals(before, linkReads);
        assertEquals(0, reads.size());
        // A contact behind no kept member: nothing to forget, nothing to draw again.
        AirMemberContacts.forgetContact(repeat("12", 32));
        assertEquals(3, heard);
    }

    @Test
    public void a_contact_added_again_by_their_id_shows_their_photo_once_it_comes()
    {
        // The contact behind the member was removed: the exchange's rows keep the link, which shows nothing.
        link(GROUP, MEMBER_D, CONTACT_D);
        AirMemberContacts.photoOf(GROUP, MEMBER_D);
        runReads();
        assertNull(AirMemberContacts.photoOf(GROUP, MEMBER_D));
        assertEquals("nothing to show: nothing to draw again", 0, heard);

        // Added again by their ID, they are behind the member again (GroupContactExchange.contactOfMember); their
        // photo comes once they are online (HelperGeneric.update_display_friend_avatar).
        contacts.put(CONTACT_D, PHOTO_B);
        AirMemberContacts.forgetContact(CONTACT_D);
        assertEquals(1, heard);
        // The screens ask again: the initials while the group is read again.
        assertNull(AirMemberContacts.photoOf(GROUP, MEMBER_D));
        runReads();
        assertEquals(2, heard);
        assertSame(PHOTO_B, AirMemberContacts.photoOf(GROUP, MEMBER_D));
    }

    @Test
    public void a_new_photo_shows_once_read_again()
    {
        link(GROUP, MEMBER_B, CONTACT_B);
        contacts.put(CONTACT_B, PHOTO_B);
        AirMemberContacts.photoOf(GROUP, MEMBER_B);
        runReads();
        assertSame(PHOTO_B, AirMemberContacts.photoOf(GROUP, MEMBER_B));

        // HelperGeneric.update_display_friend_avatar.
        contacts.put(CONTACT_B, NEW_PHOTO_B);
        AirMemberContacts.forgetContact(CONTACT_B);
        assertEquals(2, heard);
        assertNull(AirMemberContacts.photoOf(GROUP, MEMBER_B));
        runReads();
        assertEquals(3, heard);
        assertSame(NEW_PHOTO_B, AirMemberContacts.photoOf(GROUP, MEMBER_B));
    }

    @Test
    public void an_exchange_in_the_group_shows_the_new_contacts_photo()
    {
        contacts.put(CONTACT_B, PHOTO_B);
        AirMemberContacts.photoOf(GROUP, MEMBER_B);
        runReads();
        assertNull(AirMemberContacts.photoOf(GROUP, MEMBER_B));
        assertEquals("no link yet: nothing to draw again", 0, heard);

        // GroupContactExchange.confirmClaim: the contact confirmed the member (SEC-08).
        link(GROUP, MEMBER_B, CONTACT_B);
        AirMemberContacts.forgetGroup(GROUP);
        assertEquals("what was kept for the group was old", 1, heard);
        assertNull(AirMemberContacts.photoOf(GROUP, MEMBER_B));
        runReads();
        assertSame(PHOTO_B, AirMemberContacts.photoOf(GROUP, MEMBER_B));
        assertEquals(2, heard);
        // A group nothing was kept for: nothing to draw again.
        AirMemberContacts.forgetGroup(OTHER_GROUP);
        AirMemberContacts.forgetGroup("not a group");
        assertEquals(2, heard);
    }

    @Test
    public void a_link_made_while_the_group_is_read_is_not_lost()
    {
        contacts.put(CONTACT_B, PHOTO_B);
        assertNull(AirMemberContacts.photoOf(GROUP, MEMBER_B));
        // The exchange is made, and kept, while the read is on its way with the links before it.
        duringRead = () -> {
            link(GROUP, MEMBER_B, CONTACT_B);
            AirMemberContacts.forgetGroup(GROUP);
        };
        runReads();
        // The read saw the forget and read the group again.
        assertEquals(2, linkReads);
        assertSame(PHOTO_B, AirMemberContacts.photoOf(GROUP, MEMBER_B));
        assertEquals(1, heard);
    }

    @Test
    public void a_screen_that_reads_off_the_main_thread_has_the_photos_at_once()
    {
        link(GROUP, MEMBER_B, CONTACT_B);
        contacts.put(CONTACT_B, PHOTO_B);
        // AirGroupPanel.read, on its worker: read here and now, and the screen draws them itself.
        AirMemberContacts.readNow(GROUP);
        assertEquals(0, reads.size());
        assertEquals(0, heard);
        assertSame(PHOTO_B, AirMemberContacts.photoOf(GROUP, MEMBER_B));
        // Kept: the next look reads nothing.
        AirMemberContacts.readNow(GROUP);
        assertEquals(1, linkReads);
        AirMemberContacts.readNow(null);
        assertEquals(1, linkReads);
    }

    @Test
    public void another_profile_keeps_nothing_of_the_last()
    {
        link(GROUP, MEMBER_B, CONTACT_B);
        contacts.put(CONTACT_B, PHOTO_B);
        AirMemberContacts.readNow(GROUP);
        assertSame(PHOTO_B, AirMemberContacts.photoOf(GROUP, MEMBER_B));
        // TrifaToxService: a new session.
        links.clear();
        contacts.clear();
        AirMemberContacts.forgetAll();
        assertEquals(1, heard);
        assertNull(AirMemberContacts.photoOf(GROUP, MEMBER_B));
        runReads();
        assertNull(AirMemberContacts.photoOf(GROUP, MEMBER_B));
    }
}
