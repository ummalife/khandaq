package com.zoffcc.applications.trifa;

import java.util.ArrayList;
import java.util.Calendar;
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
 * KHANDAQ (MSG-06, 10.12.2026): a photo without words offers Copy Photo where Copy Text stands, iOS's rule
 * (ChatMessageMenu.swift, ChatMessageCopy); the desktop's too (GenericChatForm::copyEntryPhoto).
 * <p>
 * KHANDAQ (X-1, 10.12.2026): the items, their order and the line under them are docs/MESSAGE-MENU.md's, checked
 * against tools/message-menu (MessageMenuVectorsTest): Edit only when the edit would be taken
 * (HelperMessageEdit.editWay, docs/MESSAGE-TIME-AND-EDITS.md 3.1), Cancel sending on an album of ours still going,
 * the line "sent" for one check and "read", never "seen", the day as the language writes a short date in words and the
 * time on the system's clock (MessageClock).
 * <p>
 * KHANDAQ (16.12.2026, docs/MESSAGE-MENU.md version 2): Save to Saved Messages right after Forward, where Forward is,
 * but not in Saved Messages itself.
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
        /** KHANDAQ (MSG-06): the photo itself, of a photo without words (AirPhotoCopy). */
        COPY_PHOTO,
        TRANSLATE,
        FORWARD,
        /**
         * KHANDAQ (docs/MESSAGE-MENU.md 2.2, version 2): what Forward to Saved Messages keeps there, at once, without
         * the picker (AirForwardSend.saveToSaved).
         */
        SAVE_TO_SAVED,
        /**
         * KHANDAQ (docs/MESSAGE-MENU.md 2.1 item 10, version 3): a photo or a video that is here, into the phone's
         * gallery (MediaAlbumActions.saveOne), as Save all puts the items of an album there.
         */
        SAVE_TO_PHONE,
        /** An album's: accept every item still offered. */
        DOWNLOAD_ALL,
        /** An album's: every item that is here into the gallery. */
        SAVE_ALL,
        /** KHANDAQ (task 14): an album's: every item of ours that failed goes again, each alone in its cell. */
        SEND_AGAIN,
        /** KHANDAQ (X-1): an album's: every item of ours still going or waiting to go is stopped. */
        CANCEL_SENDING,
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
        /** KHANDAQ (docs/MESSAGE-MENU.md 2.4): it is in Saved Messages, where Save to Saved Messages is not offered. */
        boolean saved;
        /** It has words to copy, translate or forward: a text, or the caption of a photo. */
        boolean hasText;
        /** It is a text, the kind of message a forward sends again. */
        boolean isText;
        /**
         * KHANDAQ (redesign v2, C03 Select, 20.12.2026): a service line, which nobody wrote (the auto-delete timer's
         * with a person, the app's in a group). Select never picks it, so its menu has no Select.
         */
        boolean serviceLine;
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
         * KHANDAQ (task 57, NOT-06): a row from a push, which waits for its message (PushRows): Copy only, until its
         * message takes it.
         */
        boolean pushRow;
        /**
         * KHANDAQ (inbox #122): a photo, a video, a file or a voice note of its own (no album) whose bytes are here: it
         * can be forwarded (DESIGN-forward-multi.md section 3).
         */
        boolean fileHere;
        /**
         * KHANDAQ (MSG-06): a photo of its own (no album) whose bytes are here (AirPhotoCopy.of): without words it
         * offers Copy Photo, as on iOS.
         */
        boolean photoHere;
        /**
         * KHANDAQ (docs/MESSAGE-MENU.md version 3): a photo or a video of its own (no album) whose bytes are here: it
         * can be saved into the phone's gallery (Save to phone).
         */
        boolean pictureHere;
        /** Of an album: an item someone else sent is here (it can be saved into the gallery). */
        boolean albumSavable;
        /** Of an album: an item of it is offered and not accepted. */
        boolean albumWaiting;
        /** KHANDAQ (task 14): an item of ours of the album failed (Send again). */
        boolean albumFailed;
        /** KHANDAQ (X-1): an item of ours of the album still goes or waits to go (Cancel sending). */
        boolean albumGoing;

        Facts()
        {
        }
    }

    private AirMessageMenu()
    {
    }

    /**
     * The items of the menu, top to bottom. Select starts the selection of many; every message has it but a service
     * line ({@link Facts#serviceLine}).
     */
    static List<Item> items(final Facts facts)
    {
        final List<Item> items = new ArrayList<>();
        if (facts.pushRow)
        {
            items.add(Item.COPY_TEXT);
            return items;
        }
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
        else if (!facts.album && facts.photoHere)
        {
            // KHANDAQ (MSG-06): iOS's rule: words give Copy Text, a photo without words Copy Photo; an album copies its
            // caption, never one of its photos.
            items.add(Item.COPY_PHOTO);
        }
        if ((facts.hasText && facts.isText) || (facts.album && facts.albumHere) || (!facts.album && facts.fileHere))
        {
            items.add(Item.FORWARD);
            // KHANDAQ (docs/MESSAGE-MENU.md version 2): what Forward would keep in Saved Messages, but not there.
            if (!facts.saved)
            {
                items.add(Item.SAVE_TO_SAVED);
            }
        }
        // KHANDAQ (docs/MESSAGE-MENU.md version 3): the bubble of a picture carries no Save of its own any more.
        if (!facts.album && facts.pictureHere)
        {
            items.add(Item.SAVE_TO_PHONE);
        }
        if (facts.album && facts.albumWaiting)
        {
            items.add(Item.DOWNLOAD_ALL);
        }
        if (facts.album && facts.albumSavable)
        {
            items.add(Item.SAVE_ALL);
        }
        if (facts.album && facts.own && facts.albumFailed)
        {
            items.add(Item.SEND_AGAIN);
        }
        if (facts.album && facts.own && facts.albumGoing)
        {
            items.add(Item.CANCEL_SENDING);
        }
        items.add(Item.DELETE);
        if (facts.group && !facts.own && facts.canReport)
        {
            items.add(Item.REPORT);
        }
        if (!facts.serviceLine)
        {
            items.add(Item.SELECT);
        }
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
        /** KHANDAQ (X-1): one check, it left this device and no receipt came yet. */
        SENT,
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
     * covers it ({@code seenAtMs}, when that reached us), else delivered ({@code deliveredAtMs}, the receipt; for a file,
     * when its transfer ended), else sent for one that left (one check, KHANDAQ X-1), else sending, for one that waits
     * or is leaving. A failed message says nothing here: its row has Retry. Groups and Saved Messages have no footer;
     * neither has a message from the person.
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
                return new Footer(FooterKind.SENT, 0L);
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
        /** KHANDAQ (X-1): "read", never "seen": a read whose time was not kept. */
        String readNoTime;
        String deliveredToday;
        String deliveredYesterday;
        String deliveredOn;
        String deliveredNoTime;
        /** KHANDAQ (X-1): one check. */
        String sent;
        String sending;
        /** KHANDAQ (X-9): the time of day on the system's clock in the app's language (MessageClock.timePattern). */
        String timePattern = "HH:mm";
        /** KHANDAQ (X-1): a day of this year, and of another year, in words (MessageClock.dayPattern). */
        String dayPattern = "d MMM";
        String dayYearPattern = "d MMM y";

        Words()
        {
        }
    }

    /** KHANDAQ (X-1): which words the footer says (the keys of docs/MESSAGE-MENU.md 3.5 and the vectors). */
    enum FooterWords
    {
        NONE,
        SENDING,
        SENT,
        DELIVERED_TODAY,
        DELIVERED_YESTERDAY,
        DELIVERED_ON,
        DELIVERED,
        READ_TODAY,
        READ_YESTERDAY,
        READ_ON,
        READ
    }

    /** The words of {@code footer} seen from {@code nowMs} on the clock of {@code zone}. */
    static FooterWords wordsOf(final Footer footer, final long nowMs, final TimeZone zone)
    {
        switch (footer.kind)
        {
            case SENDING:
                return FooterWords.SENDING;
            case SENT:
                return FooterWords.SENT;
            case DELIVERED:
                if (footer.atMs <= 0L)
                {
                    return FooterWords.DELIVERED;
                }
                switch (dayOf(footer.atMs, nowMs, zone))
                {
                    case TODAY:
                        return FooterWords.DELIVERED_TODAY;
                    case YESTERDAY:
                        return FooterWords.DELIVERED_YESTERDAY;
                    default:
                        return FooterWords.DELIVERED_ON;
                }
            case READ:
                if (footer.atMs <= 0L)
                {
                    return FooterWords.READ;
                }
                switch (dayOf(footer.atMs, nowMs, zone))
                {
                    case TODAY:
                        return FooterWords.READ_TODAY;
                    case YESTERDAY:
                        return FooterWords.READ_YESTERDAY;
                    default:
                        return FooterWords.READ_ON;
                }
            case NONE:
            default:
                return FooterWords.NONE;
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
     * What the footer says: "today at 15:32", "yesterday at 9:05", "12 Nov at 15:32", "delivered at 3:32 PM", "sent",
     * "sending", "read". The time on the system's clock in the language's pattern ({@code words.timePattern}, as the
     * bubble writes it, X-9), the day as the language writes a short date in words ({@code dayPattern} this year,
     * {@code dayYearPattern} before; never all in figures, X-1 3.4). Empty for no footer.
     */
    static String footerText(final Footer footer, final long nowMs, final TimeZone zone, final Locale locale,
                             final Words words)
    {
        final String time = (footer.atMs > 0L) ? format(words.timePattern, footer.atMs, zone, locale) : "";
        switch (wordsOf(footer, nowMs, zone))
        {
            case READ_TODAY:
                return String.format(locale, words.readToday, time);
            case READ_YESTERDAY:
                return String.format(locale, words.readYesterday, time);
            case READ_ON:
                return String.format(locale, words.readOn, day(footer.atMs, nowMs, zone, locale, words), time);
            case READ:
                return words.readNoTime;
            case DELIVERED_TODAY:
                return String.format(locale, words.deliveredToday, time);
            case DELIVERED_YESTERDAY:
                return String.format(locale, words.deliveredYesterday, time);
            case DELIVERED_ON:
                return String.format(locale, words.deliveredOn, day(footer.atMs, nowMs, zone, locale, words), time);
            case DELIVERED:
                return words.deliveredNoTime;
            case SENT:
                return words.sent;
            case SENDING:
                return words.sending;
            case NONE:
            default:
                return "";
        }
    }

    /** A moment alone, as the line of a read writes it: "today at 15:32", "12 Nov at 15:32"; empty for none. */
    static String momentText(final long atMs, final long nowMs, final TimeZone zone, final Locale locale,
                             final Words words)
    {
        return (atMs > 0L) ? footerText(new Footer(FooterKind.READ, atMs), nowMs, zone, locale, words) : "";
    }

    private static String day(final long atMs, final long nowMs, final TimeZone zone, final Locale locale,
                              final Words words)
    {
        final boolean thisYear = dayOf(atMs, nowMs, zone) == Day.THIS_YEAR;
        return format(thisYear ? words.dayPattern : words.dayYearPattern, atMs, zone, locale);
    }

    private static String format(final String pattern, final long atMs, final TimeZone zone, final Locale locale)
    {
        return MessageClock.format(pattern, atMs, zone, locale);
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
