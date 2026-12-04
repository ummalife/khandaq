package com.zoffcc.applications.trifa;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * KHANDAQ (wave 1, 30.11.2026): the menu of a message held down, as in Telegram. What it offers, in Telegram's order
 * (on our own: Reply, Edit, Pin, Copy Text, Translate, Forward, Delete, Select; on someone else's the same without
 * Edit, and in a group Report before Select), and what its footer says of our own message in a conversation with one
 * person: read today at 15:32, delivered at 15:32, sending. Pure: AirMessagePopup asks it with what it knows of the
 * message and draws the answer. An item a message cannot have, or the device cannot do, is not offered at all.
 * A media album (owner task 4, DESIGN-media-albums.md 1.4) offers Copy Caption for Copy Text, Forward (to Saved
 * Messages, as a new album), and Download All and Save All before Delete, where Telegram has Save to Gallery.
 */
final class AirMessageMenu
{
    enum Item
    {
        REPLY,
        EDIT,
        PIN,
        UNPIN,
        COPY_TEXT,
        /** An album's: its caption (owner task 4). */
        COPY_CAPTION,
        /** KHANDAQ (owner task 1, copy link): a link of the words, under Copy Text or Copy Caption. */
        COPY_LINK,
        TRANSLATE,
        FORWARD,
        /** An album's: accept every item still offered. */
        DOWNLOAD_ALL,
        /** An album's: every item that is here into the gallery. */
        SAVE_ALL,
        /** KHANDAQ (task 14): an album's: every item of ours that failed goes again, each alone in its cell. */
        SEND_AGAIN,
        DELETE,
        REPORT,
        SELECT
    }

    /** What the menu knows of the message held down. */
    static final class Facts
    {
        /** We wrote it. */
        boolean own;
        /** It is in a group. */
        boolean group;
        /** It has words to copy, translate or forward: a text, or the caption of a photo. */
        boolean hasText;
        /** It is a text, the kind of message a forward sends again. */
        boolean isText;
        /** KHANDAQ (owner task 1, copy link): its words have a link (AirMessageLinks.linkToCopy). */
        boolean hasLink;
        boolean canReply;
        /** One of our own texts (HelperMessageEdit): the tap says why when it cannot be edited any more. */
        boolean canEdit;
        boolean canPin;
        /** It is the chat's pinned message (MessagePins). */
        boolean pinned;
        /** The device has something that translates text (AirMessagePopup.translateIntent). */
        boolean canTranslate;
        /** One message someone else wrote in a group (HelperMessageReport). */
        boolean canReport;
        /** It is a media album (MediaAlbumUi): its words are its caption, and it goes, is saved or fetched whole. */
        boolean album;
        /** Of an album: every item of it is here (it can be forwarded whole; KHANDAQ, inbox #122). */
        boolean albumHere;
        /**
         * KHANDAQ (inbox #122): a photo, a video, a file or a voice note of its own (no album) whose bytes are here: it
         * can be forwarded (DESIGN-forward-multi.md section 3).
         */
        boolean fileHere;
        /** Of an album: an item someone else sent is here (it can be saved into the gallery). */
        boolean albumSavable;
        /** Of an album: an item of it is offered and not accepted. */
        boolean albumWaiting;
        /** KHANDAQ (task 14): an item of ours of the album failed (Send again). */
        boolean albumFailed;

        Facts()
        {
        }
    }

    private AirMessageMenu()
    {
    }

    /** The items of the menu, top to bottom. Select is always there: it starts the selection of many. */
    static List<Item> items(final Facts facts)
    {
        final List<Item> items = new ArrayList<>();
        if (facts.canReply)
        {
            items.add(Item.REPLY);
        }
        if (facts.own && facts.canEdit)
        {
            items.add(Item.EDIT);
        }
        if (facts.canPin)
        {
            items.add(facts.pinned ? Item.UNPIN : Item.PIN);
        }
        if (facts.hasText)
        {
            items.add(facts.album ? Item.COPY_CAPTION : Item.COPY_TEXT);
            // KHANDAQ (owner task 1, copy link): right under it, as in Telegram, iOS and the desktop.
            if (facts.hasLink)
            {
                items.add(Item.COPY_LINK);
            }
            if (facts.canTranslate)
            {
                items.add(Item.TRANSLATE);
            }
        }
        if ((facts.hasText && facts.isText) || (facts.album && facts.albumHere) || (!facts.album && facts.fileHere))
        {
            items.add(Item.FORWARD);
        }
        if (facts.album && facts.albumWaiting)
        {
            items.add(Item.DOWNLOAD_ALL);
        }
        if (facts.album && facts.albumSavable)
        {
            items.add(Item.SAVE_ALL);
        }
        if (facts.album && facts.albumFailed)
        {
            items.add(Item.SEND_AGAIN);
        }
        items.add(Item.DELETE);
        if (facts.group && !facts.own && facts.canReport)
        {
            items.add(Item.REPORT);
        }
        items.add(Item.SELECT);
        return items;
    }

    // ---- translation ----

    enum Translation
    {
        /** Intent.ACTION_TRANSLATE (API 29): the device's translator takes the text. */
        TRANSLATE,
        /** Intent.ACTION_PROCESS_TEXT with a chooser: the apps that act on selected text. */
        PROCESS_TEXT,
        /** Nothing on the device translates: no item. */
        NONE
    }

    /** How a text is translated on this device: by its translator when it has one, else by an app that takes text. */
    static Translation translation(final int sdk, final boolean translateHandled, final boolean processTextHandled)
    {
        if (sdk >= 29 && translateHandled)
        {
            return Translation.TRANSLATE;
        }
        return processTextHandled ? Translation.PROCESS_TEXT : Translation.NONE;
    }

    // ---- the footer ----

    enum FooterKind
    {
        NONE,
        READ,
        DELIVERED,
        SENDING
    }

    static final class Footer
    {
        static final Footer NONE = new Footer(FooterKind.NONE, 0L);

        final FooterKind kind;
        /** When it was read or delivered, in ms; 0 when that is not known (read before this build). */
        final long atMs;

        Footer(final FooterKind kind, final long atMs)
        {
            this.kind = kind;
            this.atMs = Math.max(0L, atMs);
        }
    }

    /**
     * The footer of {@code status}, our own message in a conversation with one person: read when the person's seen
     * covers it ({@code seenAtMs}, when that reached us), else delivered ({@code deliveredAtMs}, the receipt), else
     * sending, for one that waits or is leaving. A failed message says nothing here: its row has Retry. Groups and
     * Saved Messages have no footer; neither has a message from the person.
     */
    static Footer footer(final boolean own, final boolean group, final boolean saved,
                         final AirConversationModel.EntryStatus status, final long seenAtMs, final long deliveredAtMs)
    {
        if (!own || group || saved || status == null)
        {
            return Footer.NONE;
        }
        switch (status)
        {
            case SEEN:
                return new Footer(FooterKind.READ, seenAtMs);
            case DELIVERED:
                return new Footer(FooterKind.DELIVERED, deliveredAtMs);
            case SENT:
            case SENDING:
            case TRANSIT:
                return new Footer(FooterKind.SENDING, 0L);
            case FAILED:
            case NONE:
            default:
                return Footer.NONE;
        }
    }

    /** The words of the footer, in the app's language: the formats with the time ({@code %1$s}) and the day. */
    static final class Words
    {
        String readToday;
        String readYesterday;
        /** "%1$s at %2$s": the day, then the time. */
        String readOn;
        String readNoTime;
        String deliveredToday;
        String deliveredYesterday;
        String deliveredOn;
        String deliveredNoTime;
        String sending;

        Words()
        {
        }
    }

    enum Day
    {
        TODAY,
        YESTERDAY,
        THIS_YEAR,
        EARLIER
    }

    /** Which day {@code atMs} was, seen from {@code nowMs} in {@code zone}. */
    static Day dayOf(final long atMs, final long nowMs, final TimeZone zone)
    {
        final Calendar now = Calendar.getInstance(zone);
        now.setTimeInMillis(nowMs);
        final Calendar then = Calendar.getInstance(zone);
        then.setTimeInMillis(atMs);
        if (sameDay(now, then))
        {
            return Day.TODAY;
        }
        final Calendar yesterday = Calendar.getInstance(zone);
        yesterday.setTimeInMillis(nowMs);
        yesterday.add(Calendar.DAY_OF_YEAR, -1);
        if (sameDay(yesterday, then))
        {
            return Day.YESTERDAY;
        }
        return now.get(Calendar.YEAR) == then.get(Calendar.YEAR) ? Day.THIS_YEAR : Day.EARLIER;
    }

    /**
     * What the footer says: "today at 15:32", "yesterday at 9:05", "12 Nov at 15:32", "delivered at 15:32", "sending".
     * The day and the time as the chat list writes them (ChatListUiHelper): HH:mm, "d MMM" this year, "dd.MM.yy"
     * before. Empty for no footer.
     */
    static String footerText(final Footer footer, final long nowMs, final TimeZone zone, final Locale locale,
                             final Words words)
    {
        switch (footer.kind)
        {
            case READ:
                return when(footer.atMs, nowMs, zone, locale, words.readToday, words.readYesterday, words.readOn,
                            words.readNoTime);
            case DELIVERED:
                return when(footer.atMs, nowMs, zone, locale, words.deliveredToday, words.deliveredYesterday,
                            words.deliveredOn, words.deliveredNoTime);
            case SENDING:
                return words.sending;
            case NONE:
            default:
                return "";
        }
    }

    private static String when(final long atMs, final long nowMs, final TimeZone zone, final Locale locale,
                               final String today, final String yesterday, final String on, final String noTime)
    {
        if (atMs <= 0L)
        {
            return noTime;
        }
        final String time = format("HH:mm", atMs, zone, locale);
        switch (dayOf(atMs, nowMs, zone))
        {
            case TODAY:
                return String.format(locale, today, time);
            case YESTERDAY:
                return String.format(locale, yesterday, time);
            case THIS_YEAR:
                return String.format(locale, on, format("d MMM", atMs, zone, locale), time);
            case EARLIER:
            default:
                return String.format(locale, on, format("dd.MM.yy", atMs, zone, locale), time);
        }
    }

    private static String format(final String pattern, final long atMs, final TimeZone zone, final Locale locale)
    {
        final SimpleDateFormat format = new SimpleDateFormat(pattern, locale);
        format.setTimeZone(zone);
        return format.format(new Date(atMs));
    }

    private static boolean sameDay(final Calendar first, final Calendar second)
    {
        return first.get(Calendar.YEAR) == second.get(Calendar.YEAR)
               && first.get(Calendar.DAY_OF_YEAR) == second.get(Calendar.DAY_OF_YEAR);
    }

    // ---- where it stands and how it moves ----

    /**
     * The top of the menu in the room it has ({@code roomTop} to {@code roomBottom}): {@code gap} under the message
     * held down when it fits there, above it otherwise, and over the message at the edge of the room when it fits
     * neither way (a message taller than the screen).
     */
    static int top(final int rowTop, final int rowBottom, final int height, final int gap, final int roomTop,
                   final int roomBottom)
    {
        final int below = rowBottom + gap;
        if (below + height <= roomBottom)
        {
            return below;
        }
        final int above = rowTop - gap - height;
        if (above >= roomTop)
        {
            return above;
        }
        return Math.max(roomTop, roomBottom - height);
    }

    /** How the menu comes and goes: the tokens of the design, and only a fade, briefly, with reduced motion. */
    static final class Motion
    {
        final float fromScale;
        final long inMs;
        final long outMs;

        Motion(final float fromScale, final long inMs, final long outMs)
        {
            this.fromScale = fromScale;
            this.inMs = inMs;
            this.outMs = outMs;
        }
    }

    /** {@code state} and {@code tap} are the duration tokens, {@code reducedMax} the cap with reduced motion. */
    static Motion motion(final boolean reduced, final long state, final long tap, final long reducedMax)
    {
        if (reduced)
        {
            return new Motion(1f, Math.min(state, reducedMax), Math.min(tap, reducedMax));
        }
        return new Motion(0.96f, state, tap);
    }
}
