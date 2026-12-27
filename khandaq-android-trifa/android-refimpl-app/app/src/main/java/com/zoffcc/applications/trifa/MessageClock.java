package com.zoffcc.applications.trifa;

import android.content.Context;
import android.text.format.DateFormat;

import androidx.annotation.Nullable;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * KHANDAQ (X-9, docs/MESSAGE-TIME-AND-EDITS.md section 2, 10.12.2026): the time of day of a message, the same on every
 * client: the system's clock, 12 or 24 hours (DateFormat.is24HourFormat: the phone's "Use 24-hour format", or its
 * region's default while it is automatic), written by the app language's own pattern for that clock (the skeleton
 * {@code Hm} or {@code hm}), never with its seconds. The days of the line under the menu of a message
 * (docs/MESSAGE-MENU.md section 3.4) are the language's short dates in words, {@code dMMM} and {@code yMMMd}.
 */
final class MessageClock
{
    /** The skeleton of a time of day on a 24-hour clock. */
    static final String SKELETON_24 = "Hm";
    /** The skeleton of a time of day on a 12-hour clock. */
    static final String SKELETON_12 = "hm";
    /** A day of this year: "12 Nov" in British English, "Nov 12" in American English. */
    static final String SKELETON_DAY = "dMMM";
    /** A day of another year: "12 Nov 2025", "Nov 12, 2025". */
    static final String SKELETON_DAY_YEAR = "yMMMd";

    private MessageClock()
    {
    }

    /** The skeleton of a time of day on the clock the system uses. */
    static String skeleton(final boolean twentyFourHours)
    {
        return twentyFourHours ? SKELETON_24 : SKELETON_12;
    }

    /** Whether the system's clock is 24 hours. */
    static boolean twentyFourHours(final Context context)
    {
        return DateFormat.is24HourFormat(context);
    }

    /** The pattern of a time of day in {@code locale} (the app's language) on the system's clock. */
    static String timePattern(final Context context, final Locale locale)
    {
        return DateFormat.getBestDateTimePattern(locale, skeleton(twentyFourHours(context)));
    }

    /** The pattern of a short day in words in {@code locale}: with its year for another year. */
    static String dayPattern(final Locale locale, final boolean withYear)
    {
        return DateFormat.getBestDateTimePattern(locale, withYear ? SKELETON_DAY_YEAR : SKELETON_DAY);
    }

    /** The pattern last asked for, by its language and clock: getBestDateTimePattern is asked once per change. */
    private static final Object PATTERN_LOCK = new Object();
    private static String patternKey = null;
    private static String pattern = null;

    /**
     * KHANDAQ (X-9 2.3): the time of day of a message wherever the app writes one (the bubble, the line under the menu,
     * the chat list for today, the In transit tray): the system's clock, the app language's pattern. Without a context
     * (none yet), 24 hours. Its digits are the caller's to put in the language's (AirUi.localDigits).
     */
    static String timeOfDay(@Nullable final Context context, final long atMs)
    {
        final Locale locale = (context != null) ? AirUi.locale(context) : Locale.getDefault();
        boolean twentyFour = true;
        try
        {
            twentyFour = (context == null) || twentyFourHours(context);
        }
        catch (RuntimeException e)
        {
            // A context whose settings cannot be read: 24 hours, as before.
        }
        return format(cachedPattern(locale, twentyFour), atMs, TimeZone.getDefault(), locale);
    }

    private static String cachedPattern(final Locale locale, final boolean twentyFour)
    {
        final String key = locale.toLanguageTag() + (twentyFour ? "|24" : "|12");
        synchronized (PATTERN_LOCK)
        {
            if (key.equals(patternKey))
            {
                return pattern;
            }
        }
        String best;
        try
        {
            best = DateFormat.getBestDateTimePattern(locale, skeleton(twentyFour));
        }
        catch (RuntimeException e)
        {
            best = twentyFour ? "HH:mm" : "h:mm a";
        }
        synchronized (PATTERN_LOCK)
        {
            patternKey = key;
            pattern = best;
        }
        return best;
    }

    /**
     * KHANDAQ (inbox #198, docs/MESSAGE-TIME-AND-EDITS.md section 2.4): the one moment a message is dated by, wherever the
     * app shows its time (the bubble, the row of the list of chats) and in the head of a reply to it: ours when we sent
     * it; another's when it says it was sent ({@code sentMs}: the msgV3 trailer of a text to a person, the record of a
     * group's history, the {@code created} of a group's file), never later than it came here ({@code arrivedMs}); when
     * it came, for one that says no such time. 0 or less for a time not known.
     */
    static long shownMs(final boolean ours, final long sentMs, final long arrivedMs)
    {
        final long sent = Math.max(0L, sentMs);
        final long came = Math.max(0L, arrivedMs);
        if (ours || (came == 0L))
        {
            return (sent > 0L) ? sent : came;
        }
        return (sent > 0L) ? Math.min(sent, came) : came;
    }

    /** The moment of a message of a person or of Saved Messages (a row of ours there, sent then). */
    static long shownMs(final com.zoffcc.applications.sorm.Message m)
    {
        return shownMs(m.direction == 1, m);
    }

    /**
     * KHANDAQ (version 11, docs/MESSAGE-TIME-AND-EDITS.md 2.4, 2): the moment of a row of a chat with a person or of
     * Saved Messages, ours as the screen that shows it says (HelperGeneric.format_chat_message_time): a person's text
     * that stands where it came (DirectTextPlace) by the second it says, never more than 2 s before it came nor after
     * it; any other row as before.
     */
    static long shownMs(final boolean ours, final com.zoffcc.applications.sorm.Message m)
    {
        if (!ours && DirectTextPlace.standsWhereItCame(m) && (m.sent_timestamp > 0L))
        {
            return DirectTextPlace.shownMs(m.sent_timestamp, m.rcvd_timestamp);
        }
        return shownMs(ours, m.sent_timestamp, m.rcvd_timestamp);
    }

    /**
     * The moment of a message of a group: ours when we sent it; a row that says its time ({@code saysItsTime}) by it,
     * never after it came here; a member's live text when it came, as it says no time of its own (the sent of its row
     * is a stamp of this device, QA live 0.2.61).
     */
    static long shownMs(final boolean ours, final boolean saysItsTime, final long sentMs, final long arrivedMs)
    {
        if (!ours && !saysItsTime && (arrivedMs > 0L))
        {
            return arrivedMs;
        }
        return shownMs(ours, sentMs, arrivedMs);
    }

    /**
     * Whether a row of a group says a time its message says: the record of a row of the group's history, or,
     * KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12), a member's file, whose row keeps the {@code created} of its
     * first packet never later than it came (HelperGroup), or when it came for a sender that wrote none. A file kept
     * before GRP-24 has its arrival there, so it says the same as before. KHANDAQ (MSG-35,
     * docs/MESSAGE-TIME-AND-EDITS.md section 2.5): a member's text that waited, whose author's packet 02 69 said when
     * it was written ({@code written_timestamp}, GroupWrittenTime).
     */
    static boolean saysItsTime(final com.zoffcc.applications.sorm.GroupMessage m)
    {
        return m.was_synced || (m.TRIFA_MESSAGE_TYPE == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value)
               || (m.written_timestamp > 0L);
    }

    /** The time a row of a group says its message was sent: its author's 02 69 for a text that waited, else sent. */
    static long saidMs(final com.zoffcc.applications.sorm.GroupMessage m)
    {
        return (m.written_timestamp > 0L) ? m.written_timestamp : m.sent_timestamp;
    }

    /** The moment of a message of a group, by its direction and whether its row says its time. */
    static long shownMs(final com.zoffcc.applications.sorm.GroupMessage m)
    {
        return shownMs(m.direction == 1, saysItsTime(m), saidMs(m), m.rcvd_timestamp);
    }

    /**
     * The time a member's record of a row of the group's history carries (01 02, NewMemberHistory): the moment it dates
     * the row by for a text its author's 02 69 dated (MSG-35, section 2.5 rule 6), so that time goes on with it; else
     * the row's sent, as before.
     */
    static long recordMs(final com.zoffcc.applications.sorm.GroupMessage m)
    {
        return (m.written_timestamp > 0L) ? shownMs(m) : m.sent_timestamp;
    }

    /** {@code atMs} by {@code pattern} on the clock of {@code zone}, in {@code locale}. */
    static String format(final String pattern, final long atMs, final TimeZone zone, final Locale locale)
    {
        final SimpleDateFormat format = new SimpleDateFormat(pattern, locale);
        format.setTimeZone(zone);
        return format.format(new Date(atMs));
    }
}
