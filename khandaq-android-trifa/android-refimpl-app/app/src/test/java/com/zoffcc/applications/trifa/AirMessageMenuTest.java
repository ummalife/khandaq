package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

import static com.zoffcc.applications.trifa.AirMessageMenu.Item.COPY_CAPTION;
import static com.zoffcc.applications.trifa.AirMessageMenu.Item.COPY_LINK;
import static com.zoffcc.applications.trifa.AirMessageMenu.Item.COPY_TEXT;
import static com.zoffcc.applications.trifa.AirMessageMenu.Item.DELETE;
import static com.zoffcc.applications.trifa.AirMessageMenu.Item.EDIT;
import static com.zoffcc.applications.trifa.AirMessageMenu.Item.FORWARD;
import static com.zoffcc.applications.trifa.AirMessageMenu.Item.PIN;
import static com.zoffcc.applications.trifa.AirMessageMenu.Item.REPLY;
import static com.zoffcc.applications.trifa.AirMessageMenu.Item.REPORT;
import static com.zoffcc.applications.trifa.AirMessageMenu.Item.SELECT;
import static com.zoffcc.applications.trifa.AirMessageMenu.Item.TRANSLATE;
import static com.zoffcc.applications.trifa.AirMessageMenu.Item.UNPIN;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (wave 1, 30.11.2026): the menu of a message held down (AirMessageMenu): which items a message gets and in
 * which order, what the footer says of our own message to one person and how it writes the day, where the menu stands
 * and how it moves.
 */
public class AirMessageMenuTest
{
    private static final TimeZone ZONE = TimeZone.getTimeZone("Europe/Istanbul");
    private static final Locale RU = new Locale("ru");

    // ---- the items ----

    @Test
    public void our_own_text_gets_telegrams_items_in_telegrams_order()
    {
        assertEquals(Arrays.asList(REPLY, EDIT, PIN, COPY_TEXT, TRANSLATE, FORWARD, DELETE, SELECT),
                     AirMessageMenu.items(text(true, false)));
    }

    @Test
    public void someone_elses_text_has_no_edit_and_one_in_a_group_has_report_before_select()
    {
        final AirMessageMenu.Facts direct = text(false, false);
        direct.canEdit = true;
        assertEquals(Arrays.asList(REPLY, PIN, COPY_TEXT, TRANSLATE, FORWARD, DELETE, SELECT),
                     AirMessageMenu.items(direct));

        final AirMessageMenu.Facts group = text(false, true);
        group.canReport = true;
        assertEquals(Arrays.asList(REPLY, PIN, COPY_TEXT, TRANSLATE, FORWARD, DELETE, REPORT, SELECT),
                     AirMessageMenu.items(group));
        // Report is for someone else's message only, and only where HelperMessageReport offers it.
        final AirMessageMenu.Facts ownInGroup = text(true, true);
        ownInGroup.canReport = true;
        assertFalse(AirMessageMenu.items(ownInGroup).contains(REPORT));
        final AirMessageMenu.Facts inDirect = text(false, false);
        inDirect.canReport = true;
        assertFalse(AirMessageMenu.items(inDirect).contains(REPORT));
        group.canReport = false;
        assertFalse(AirMessageMenu.items(group).contains(REPORT));
    }

    @Test
    public void without_a_translator_on_the_device_there_is_no_translate()
    {
        final AirMessageMenu.Facts facts = text(true, false);
        facts.canTranslate = false;
        assertEquals(Arrays.asList(REPLY, EDIT, PIN, COPY_TEXT, FORWARD, DELETE, SELECT), AirMessageMenu.items(facts));
    }

    @Test
    public void a_file_not_here_has_neither_copy_nor_translate_nor_forward()
    {
        final AirMessageMenu.Facts file = new AirMessageMenu.Facts();
        file.own = true;
        file.canReply = true;
        file.canPin = true;
        file.canTranslate = true;
        assertEquals(Arrays.asList(REPLY, PIN, DELETE, SELECT), AirMessageMenu.items(file));

        // A photo with a caption: its words can be copied and translated; its bytes are not here, so no Forward.
        file.hasText = true;
        assertEquals(Arrays.asList(REPLY, PIN, COPY_TEXT, TRANSLATE, DELETE, SELECT), AirMessageMenu.items(file));
    }

    /** KHANDAQ (inbox #122, G1): a photo, a video, a file or a voice note whose bytes are here is forwarded too. */
    @Test
    public void a_file_here_offers_forward()
    {
        final AirMessageMenu.Facts file = new AirMessageMenu.Facts();
        file.own = true;
        file.canReply = true;
        file.canPin = true;
        file.fileHere = true;
        assertEquals(Arrays.asList(REPLY, PIN, FORWARD, DELETE, SELECT), AirMessageMenu.items(file));
        file.hasText = true;
        file.canTranslate = true;
        assertEquals(Arrays.asList(REPLY, PIN, COPY_TEXT, TRANSLATE, FORWARD, DELETE, SELECT),
                     AirMessageMenu.items(file));
    }

    @Test
    public void the_pinned_message_offers_unpin_and_what_cannot_be_pinned_offers_neither()
    {
        final AirMessageMenu.Facts facts = text(false, false);
        facts.pinned = true;
        final List<AirMessageMenu.Item> items = AirMessageMenu.items(facts);
        assertTrue(items.contains(UNPIN));
        assertFalse(items.contains(PIN));
        assertEquals(1, items.indexOf(UNPIN));

        facts.canPin = false;
        assertFalse(AirMessageMenu.items(facts).contains(PIN));
        assertFalse(AirMessageMenu.items(facts).contains(UNPIN));
    }

    @Test
    public void reply_and_edit_follow_what_the_selection_allows()
    {
        final AirMessageMenu.Facts facts = text(true, false);
        facts.canReply = false;
        facts.canEdit = false;
        assertEquals(Arrays.asList(PIN, COPY_TEXT, TRANSLATE, FORWARD, DELETE, SELECT), AirMessageMenu.items(facts));
        // Edit is never offered on someone else's message, whatever the selection says.
        facts.own = false;
        facts.canEdit = true;
        assertFalse(AirMessageMenu.items(facts).contains(EDIT));
    }

    /** KHANDAQ (owner task 1, copy link): Copy link right under Copy Text or Copy Caption, for words with a link. */
    @Test
    public void words_with_a_link_have_copy_link_right_under_copy_and_others_have_none()
    {
        final AirMessageMenu.Facts own = text(true, false);
        own.hasLink = true;
        assertEquals(Arrays.asList(REPLY, EDIT, PIN, COPY_TEXT, COPY_LINK, TRANSLATE, FORWARD, DELETE, SELECT),
                     AirMessageMenu.items(own));

        final AirMessageMenu.Facts group = text(false, true);
        group.hasLink = true;
        group.canReport = true;
        assertEquals(Arrays.asList(REPLY, PIN, COPY_TEXT, COPY_LINK, TRANSLATE, FORWARD, DELETE, REPORT, SELECT),
                     AirMessageMenu.items(group));

        // Words without a link: no Copy link, in a chat with a person and in a group.
        assertFalse(AirMessageMenu.items(text(true, false)).contains(COPY_LINK));
        assertFalse(AirMessageMenu.items(text(false, true)).contains(COPY_LINK));

        // The caption of a photo, and of an album, under its Copy.
        final AirMessageMenu.Facts photo = new AirMessageMenu.Facts();
        photo.canReply = true;
        photo.hasText = true;
        photo.hasLink = true;
        assertEquals(Arrays.asList(REPLY, COPY_TEXT, COPY_LINK, DELETE, SELECT), AirMessageMenu.items(photo));
        photo.album = true;
        assertEquals(Arrays.asList(REPLY, COPY_CAPTION, COPY_LINK, DELETE, SELECT), AirMessageMenu.items(photo));

        // Nothing to copy, no link to copy.
        photo.hasText = false;
        assertFalse(AirMessageMenu.items(photo).contains(COPY_LINK));
    }

    @Test
    public void delete_and_select_are_always_there_select_last()
    {
        final AirMessageMenu.Facts bare = new AirMessageMenu.Facts();
        assertEquals(Arrays.asList(DELETE, SELECT), AirMessageMenu.items(bare));
    }

    @Test
    public void translation_goes_to_the_devices_translator_then_to_the_apps_that_take_text_then_nowhere()
    {
        assertEquals(AirMessageMenu.Translation.TRANSLATE, AirMessageMenu.translation(29, true, true));
        assertEquals(AirMessageMenu.Translation.TRANSLATE, AirMessageMenu.translation(36, true, false));
        assertEquals(AirMessageMenu.Translation.PROCESS_TEXT, AirMessageMenu.translation(36, false, true));
        // ACTION_TRANSLATE came with Android 10: below it only the apps that take text.
        assertEquals(AirMessageMenu.Translation.PROCESS_TEXT, AirMessageMenu.translation(28, true, true));
        assertEquals(AirMessageMenu.Translation.NONE, AirMessageMenu.translation(28, true, false));
        assertEquals(AirMessageMenu.Translation.NONE, AirMessageMenu.translation(36, false, false));
    }

    // ---- the footer ----

    @Test
    public void read_wins_over_delivered_and_delivered_over_sending()
    {
        final long seen = at(2026, Calendar.NOVEMBER, 30, 15, 32);
        final long delivered = at(2026, Calendar.NOVEMBER, 30, 15, 30);
        AirMessageMenu.Footer footer = footer(AirConversationModel.EntryStatus.SEEN, seen, delivered);
        assertEquals(AirMessageMenu.FooterKind.READ, footer.kind);
        assertEquals(seen, footer.atMs);

        footer = footer(AirConversationModel.EntryStatus.DELIVERED, 0L, delivered);
        assertEquals(AirMessageMenu.FooterKind.DELIVERED, footer.kind);
        assertEquals(delivered, footer.atMs);

        for (AirConversationModel.EntryStatus leaving : new AirConversationModel.EntryStatus[]{
                AirConversationModel.EntryStatus.SENT, AirConversationModel.EntryStatus.SENDING,
                AirConversationModel.EntryStatus.TRANSIT})
        {
            assertEquals(leaving.name(), AirMessageMenu.FooterKind.SENDING, footer(leaving, 0L, 0L).kind);
        }
        // A failed message has Retry on its row; the menu says nothing of it.
        assertEquals(AirMessageMenu.FooterKind.NONE, footer(AirConversationModel.EntryStatus.FAILED, 0L, 0L).kind);
    }

    @Test
    public void only_our_own_messages_to_one_person_have_a_footer()
    {
        final AirConversationModel.EntryStatus seen = AirConversationModel.EntryStatus.SEEN;
        assertEquals(AirMessageMenu.FooterKind.NONE, AirMessageMenu.footer(false, false, false, seen, 1L, 1L).kind);
        assertEquals(AirMessageMenu.FooterKind.NONE, AirMessageMenu.footer(true, true, false, seen, 1L, 1L).kind);
        assertEquals(AirMessageMenu.FooterKind.NONE, AirMessageMenu.footer(true, false, true, seen, 1L, 1L).kind);
        assertEquals(AirMessageMenu.FooterKind.NONE, AirMessageMenu.footer(true, false, false, null, 1L, 1L).kind);
        assertEquals(AirMessageMenu.FooterKind.READ, AirMessageMenu.footer(true, false, false, seen, 1L, 1L).kind);
    }

    @Test
    public void the_footer_says_today_yesterday_or_the_date_with_the_time()
    {
        final long now = at(2026, Calendar.NOVEMBER, 30, 18, 0);
        final AirMessageMenu.Words ru = russian();

        assertEquals("сегодня в 15:32", text(AirMessageMenu.FooterKind.READ, at(2026, Calendar.NOVEMBER, 30, 15, 32),
                                              now, ru));
        assertEquals("сегодня в 00:05", text(AirMessageMenu.FooterKind.READ, at(2026, Calendar.NOVEMBER, 30, 0, 5),
                                              now, ru));
        assertEquals("вчера в 23:59", text(AirMessageMenu.FooterKind.READ, at(2026, Calendar.NOVEMBER, 29, 23, 59),
                                            now, ru));
        assertEquals("12 нояб. в 15:32", text(AirMessageMenu.FooterKind.READ,
                                               at(2026, Calendar.NOVEMBER, 12, 15, 32), now, ru));
        assertEquals("31.12.25 в 09:00", text(AirMessageMenu.FooterKind.READ,
                                               at(2025, Calendar.DECEMBER, 31, 9, 0), now, ru));
        // Read before this build: when is not known.
        assertEquals("прочитано", text(AirMessageMenu.FooterKind.READ, 0L, now, ru));

        assertEquals("доставлено в 15:30", text(AirMessageMenu.FooterKind.DELIVERED,
                                                 at(2026, Calendar.NOVEMBER, 30, 15, 30), now, ru));
        assertEquals("доставлено вчера в 08:01", text(AirMessageMenu.FooterKind.DELIVERED,
                                                       at(2026, Calendar.NOVEMBER, 29, 8, 1), now, ru));
        assertEquals("доставлено 2 нояб. в 10:00", text(AirMessageMenu.FooterKind.DELIVERED,
                                                         at(2026, Calendar.NOVEMBER, 2, 10, 0), now, ru));
        assertEquals("доставлено", text(AirMessageMenu.FooterKind.DELIVERED, 0L, now, ru));
        assertEquals("отправляется", text(AirMessageMenu.FooterKind.SENDING, 0L, now, ru));
        assertEquals("", text(AirMessageMenu.FooterKind.NONE, 0L, now, ru));
    }

    @Test
    public void the_day_turns_at_midnight_of_the_phones_zone_and_the_year_at_new_year()
    {
        final long now = at(2026, Calendar.JANUARY, 1, 0, 30);
        assertEquals(AirMessageMenu.Day.TODAY, AirMessageMenu.dayOf(at(2026, Calendar.JANUARY, 1, 0, 0), now, ZONE));
        assertEquals(AirMessageMenu.Day.YESTERDAY,
                     AirMessageMenu.dayOf(at(2025, Calendar.DECEMBER, 31, 23, 59), now, ZONE));
        assertEquals(AirMessageMenu.Day.EARLIER,
                     AirMessageMenu.dayOf(at(2025, Calendar.DECEMBER, 30, 12, 0), now, ZONE));
        assertEquals(AirMessageMenu.Day.THIS_YEAR,
                     AirMessageMenu.dayOf(at(2026, Calendar.MARCH, 3, 12, 0), at(2026, Calendar.MAY, 1, 9, 0), ZONE));

        final AirMessageMenu.Words en = english();
        final long nov = at(2026, Calendar.NOVEMBER, 30, 18, 0);
        assertEquals("today at 15:32", AirMessageMenu.footerText(
                new AirMessageMenu.Footer(AirMessageMenu.FooterKind.READ, at(2026, Calendar.NOVEMBER, 30, 15, 32)),
                nov, ZONE, Locale.US, en));
        assertEquals("12 Nov at 15:32", AirMessageMenu.footerText(
                new AirMessageMenu.Footer(AirMessageMenu.FooterKind.READ, at(2026, Calendar.NOVEMBER, 12, 15, 32)),
                nov, ZONE, Locale.US, en));
    }

    // ---- where it stands, how it moves ----

    @Test
    public void the_menu_stands_under_the_message_above_it_without_room_and_inside_the_screen_always()
    {
        // Under it, the gap between.
        assertEquals(208, AirMessageMenu.top(100, 200, 300, 8, 0, 1000));
        // No room under it: above it.
        assertEquals(492, AirMessageMenu.top(800, 900, 300, 8, 0, 1000));
        // Room neither way (a long message): at the bottom of the room, over the message.
        assertEquals(500, AirMessageMenu.top(100, 900, 500, 8, 0, 1000));
        // Taller than the room: from the top of the room.
        assertEquals(40, AirMessageMenu.top(100, 900, 1200, 8, 40, 1000));
        // The room starts under the status bar.
        assertEquals(500, AirMessageMenu.top(60, 900, 500, 8, 60, 1000));
    }

    @Test
    public void it_comes_scaled_from_096_in_the_state_time_and_goes_in_the_tap_time_or_only_fades_briefly()
    {
        final AirMessageMenu.Motion full = AirMessageMenu.motion(false, 200, 120, 120);
        assertEquals(0.96f, full.fromScale, 0f);
        assertEquals(200L, full.inMs);
        assertEquals(120L, full.outMs);

        final AirMessageMenu.Motion reduced = AirMessageMenu.motion(true, 200, 120, 120);
        assertEquals(1f, reduced.fromScale, 0f);
        assertTrue(reduced.inMs <= 120L);
        assertTrue(reduced.outMs <= 120L);
    }

    // ---- fixtures ----

    /** A text with everything allowed, as one of ours or someone else's. */
    private static AirMessageMenu.Facts text(final boolean own, final boolean group)
    {
        final AirMessageMenu.Facts facts = new AirMessageMenu.Facts();
        facts.own = own;
        facts.group = group;
        facts.hasText = true;
        facts.isText = true;
        facts.canReply = true;
        facts.canEdit = own;
        facts.canPin = true;
        facts.canTranslate = true;
        return facts;
    }

    private static AirMessageMenu.Footer footer(final AirConversationModel.EntryStatus status, final long seenAt,
                                                final long deliveredAt)
    {
        return AirMessageMenu.footer(true, false, false, status, seenAt, deliveredAt);
    }

    private static String text(final AirMessageMenu.FooterKind kind, final long atMs, final long nowMs,
                               final AirMessageMenu.Words words)
    {
        return AirMessageMenu.footerText(new AirMessageMenu.Footer(kind, atMs), nowMs, ZONE, RU, words);
    }

    private static long at(final int year, final int month, final int day, final int hour, final int minute)
    {
        final Calendar calendar = Calendar.getInstance(ZONE);
        calendar.clear();
        calendar.set(year, month, day, hour, minute, 0);
        return calendar.getTimeInMillis();
    }

    /** The Russian strings of values-ru/strings_air.xml. */
    private static AirMessageMenu.Words russian()
    {
        final AirMessageMenu.Words words = new AirMessageMenu.Words();
        words.readToday = "сегодня в %1$s";
        words.readYesterday = "вчера в %1$s";
        words.readOn = "%1$s в %2$s";
        words.readNoTime = "прочитано";
        words.deliveredToday = "доставлено в %1$s";
        words.deliveredYesterday = "доставлено вчера в %1$s";
        words.deliveredOn = "доставлено %1$s в %2$s";
        words.deliveredNoTime = "доставлено";
        words.sending = "отправляется";
        return words;
    }

    private static AirMessageMenu.Words english()
    {
        final AirMessageMenu.Words words = new AirMessageMenu.Words();
        words.readToday = "today at %1$s";
        words.readYesterday = "yesterday at %1$s";
        words.readOn = "%1$s at %2$s";
        words.readNoTime = "read";
        words.deliveredToday = "delivered at %1$s";
        words.deliveredYesterday = "delivered yesterday at %1$s";
        words.deliveredOn = "delivered %1$s at %2$s";
        words.deliveredNoTime = "delivered";
        words.sending = "sending";
        return words;
    }
}
