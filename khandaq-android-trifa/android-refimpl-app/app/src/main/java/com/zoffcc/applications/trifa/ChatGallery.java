package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * KHANDAQ (redesign v2, MED-29, docs/CHAT-GALLERY.md): the rules of the gallery of a chat, apart from the screen
 * (ChatMediaGalleryActivity), checked against every vector of tools/chat-gallery/chat_gallery_vectors.json: the tab
 * of a file (section 3), what it shows (section 2), its order and its days (section 4), and where an item stands and
 * what a tap on it does (sections 5 and 6). Nothing here reads the database or a file.
 */
final class ChatGallery
{
    /** The tabs, in their order on the screen. */
    enum Tab
    {
        MEDIA,
        FILES,
        VOICE
    }

    /** What a file message is in the gallery. */
    enum Kind
    {
        PHOTO(Tab.MEDIA),
        VIDEO(Tab.MEDIA),
        FILE(Tab.FILES),
        VOICE(Tab.VOICE),
        CIRCLE(Tab.VOICE);

        final Tab tab;

        Kind(final Tab tab)
        {
            this.tab = tab;
        }
    }

    /** Where the sending or the download of a file stands, as its entry in the log reads it. */
    enum Transfer
    {
        /** Theirs: all its bytes are here. Ours: sent. */
        DONE,
        /** Theirs offered: it waits for Accept, for its download by itself or for its sender. */
        OFFERED,
        /** Under way, or held with its progress kept. */
        MOVING,
        /** Under way while its connection is gone, its progress kept. */
        WAITS_CONNECTION,
        /** Stopped or failed. */
        STOPPED,
        /** Theirs declined here. */
        DECLINED,
        /** Ours while its copy for sending is made. */
        PREPARING
    }

    /** Section 5: where an item stands. Each but HERE is the item's mark. */
    enum State
    {
        HERE,
        PREPARING,
        WAITING,
        COMING,
        STOPPED,
        UNSHOWN
    }

    /**
     * Section 6, item 5 (version 2): what a tap on an item that is not here does where it stands, the gallery staying
     * open. Vectors: state's inPlace.
     */
    enum InPlace
    {
        /** Its download starts, the one its entry's Download or Download again starts. */
        DOWNLOAD,
        /** A file of Khandaq Community held here is shown, as its entry's Show shows it (MED-11). */
        SHOW,
        /** It is on its way: nothing more starts. */
        WAIT
    }

    /** Section 6: what a tap on an item does. */
    enum Tap
    {
        /** The app's viewer. */
        VIEW,
        /** As a tap on its entry opens it. */
        OPEN,
        /** It plays in its row. */
        PLAY,
        /** The gallery closes and the conversation brings its message up. */
        MESSAGE
    }

    private ChatGallery()
    {
    }

    // ---- section 3: the tab ----

    /**
     * The kind of a file message, by the first that holds: a circle, a voice note, a photo or a video
     * ({@code picture}, by its name before its bytes and by the client's log after), anything else a file.
     */
    static Kind kindOf(final boolean circle, final boolean voiceNote,
                       @Nullable final LargeFileRules.TheirFileKind picture)
    {
        if (circle)
        {
            return Kind.CIRCLE;
        }
        if (voiceNote)
        {
            return Kind.VOICE;
        }
        if (picture == LargeFileRules.TheirFileKind.PHOTO)
        {
            return Kind.PHOTO;
        }
        return (picture == LargeFileRules.TheirFileKind.VIDEO) ? Kind.VIDEO : Kind.FILE;
    }

    /**
     * The kind of a file by its name, its size and its id alone (the vectors' {@code tab}): a circle by its tag, a
     * voice note by its name, a photo or a video by the letters of its name on a client that does or does not decode
     * an AVIF ({@code avifDecodes}).
     */
    static Kind kindOfName(@Nullable final String name, final long size, @Nullable final String idHex,
                           final boolean avifDecodes)
    {
        final String shown = (name == null) ? "" : name;
        return kindOf(VideoMessages.kindOf(shown, size, idHex).isCircle(),
                      AutoDownloadPreference.isVoiceNoteName(shown),
                      LargeFileRules.kindBeforeBytes(shown, avifDecodes));
    }

    // ---- section 2: what it shows ----

    /**
     * The rows of the log the gallery shows, one by one in the log's order, and the earliest end still to come among
     * them: the gallery reads again at that end.
     */
    static final class Shown
    {
        private long nextEndMs = 0L;

        /**
         * Whether a row shows: none past its end ({@code endMs} at {@code nowMs} or before; 0 for none), none of a
         * member hidden in the group, none of ours in the In transit tray.
         */
        boolean shows(final long endMs, final boolean hiddenMember, final boolean tray, final long nowMs)
        {
            if (hiddenMember || tray || ((endMs > 0L) && (endMs <= nowMs)))
            {
                return false;
            }
            if ((endMs > 0L) && ((nextEndMs == 0L) || (endMs < nextEndMs)))
            {
                nextEndMs = endMs;
            }
            return true;
        }

        /** The earliest end among the rows shown so far; 0 when none of them has one. */
        long nextEndMs()
        {
            return nextEndMs;
        }
    }

    // ---- section 4: the order and the days ----

    /** An item of a tab with what its place needs: its shown time and its album (null for none) and index. */
    static final class Placed<T>
    {
        final T item;
        final long timeMs;
        @Nullable
        final String album;
        final int index;

        Placed(final T item, final long timeMs, @Nullable final String album, final int index)
        {
            this.item = item;
            this.timeMs = timeMs;
            this.album = album;
            this.index = index;
        }
    }

    /** A day of a tab: its date (yyyymmdd), its mark, a time on it, and its items in the order shown. */
    static final class Section<T>
    {
        final int day;
        final AirConversationModel.DayKind mark;
        final long timeMs;
        final List<T> items = new ArrayList<>();

        Section(final int day, final AirConversationModel.DayKind mark, final long timeMs)
        {
            this.day = day;
            this.mark = mark;
            this.timeMs = timeMs;
        }
    }

    /** One place in the gallery: an item alone, or an album, at the place and the time of its first row. */
    private static final class Unit<T>
    {
        final long timeMs;
        final List<Placed<T>> items = new ArrayList<>();

        Unit(final long timeMs)
        {
            this.timeMs = timeMs;
        }
    }

    /**
     * Section 4: the items of a tab, given in the log's order, as the gallery shows them. An album is one unit at the
     * place of its earliest row, its items in its order; the units go newest first, by the log reversed; each stands
     * under the local day ({@code zone}) of its first row; the days newest first, each once.
     */
    static <T> List<Section<T>> sections(final List<Placed<T>> logOrder, final long nowMs, final TimeZone zone)
    {
        final List<Unit<T>> units = new ArrayList<>();
        final Map<String, Unit<T>> albums = new HashMap<>();
        for (final Placed<T> placed : logOrder)
        {
            Unit<T> unit = (placed.album == null) ? null : albums.get(placed.album);
            if (unit == null)
            {
                unit = new Unit<>(placed.timeMs);
                units.add(unit);
                if (placed.album != null)
                {
                    albums.put(placed.album, unit);
                }
            }
            unit.items.add(placed);
        }
        final Calendar calendar = Calendar.getInstance(zone);
        final Map<Integer, Section<T>> days = new HashMap<>();
        final List<Section<T>> order = new ArrayList<>();
        for (int u = units.size() - 1; u >= 0; u--)
        {
            final Unit<T> unit = units.get(u);
            // A stable sort: an album's items by their index, the log's order between equal ones.
            Collections.sort(unit.items, (a, b) -> Integer.compare(a.index, b.index));
            final int day = dayOf(calendar, unit.timeMs);
            Section<T> section = days.get(day);
            if (section == null)
            {
                section = new Section<>(day, AirConversationModel.dayKind(unit.timeMs, nowMs, zone), unit.timeMs);
                days.put(day, section);
                order.add(section);
            }
            for (final Placed<T> placed : unit.items)
            {
                section.items.add(placed.item);
            }
        }
        Collections.sort(order, (a, b) -> Integer.compare(b.day, a.day));
        return order;
    }

    private static int dayOf(final Calendar calendar, final long ms)
    {
        calendar.setTimeInMillis(ms);
        return calendar.get(Calendar.YEAR) * 10000 + (calendar.get(Calendar.MONTH) + 1) * 100
               + calendar.get(Calendar.DAY_OF_MONTH);
    }

    // ---- sections 5 and 6: an item not here, and a tap ----

    /**
     * Where an item stands: ours is here once its copy for sending is made, whatever its sending does; theirs once
     * its bytes are all here, and then still not shown in Khandaq Community until its Show ({@code unshown}, MED-11).
     */
    static State stateOf(final boolean ours, final Transfer transfer, final boolean unshown)
    {
        if (ours)
        {
            return (transfer == Transfer.PREPARING) ? State.PREPARING : State.HERE;
        }
        switch (transfer)
        {
            case DONE:
                return unshown ? State.UNSHOWN : State.HERE;
            case OFFERED:
                return State.WAITING;
            case MOVING:
            case WAITS_CONNECTION:
                return State.COMING;
            case STOPPED:
            case DECLINED:
            case PREPARING:
            default:
                return State.STOPPED;
        }
    }

    /**
     * Section 6, item 5: what a tap on an item that is not here does where it stands; null for one that is here, whose
     * tap is its kind's (tapOf).
     */
    @Nullable
    static InPlace inPlace(final State state)
    {
        switch (state)
        {
            case WAITING:
            case STOPPED:
                return InPlace.DOWNLOAD;
            case UNSHOWN:
                return InPlace.SHOW;
            case COMING:
            case PREPARING:
                return InPlace.WAIT;
            case HERE:
            default:
                return null;
        }
    }

    /** One page of the viewer opened from the gallery: its item, and its place among its album's items that are here. */
    static final class Page<T>
    {
        final T item;
        /** From 1; 0 for an item that is no album's. */
        final int place;
        /** The album's items that are here; 0 for an item that is no album's. */
        final int count;

        Page(final T item, final int place, final int count)
        {
            this.item = item;
            this.place = place;
            this.count = count;
        }
    }

    /**
     * Section 6, item 1 (version 2): the pages of the viewer opened from Photos and videos, in the gallery's order (the
     * sections given, the newest day first; an album's items together, in its order): every photo and video that is
     * here ({@code viewable}), an item of an album numbered among the album's items that are here ({@code albumOf}: the
     * same object for the items of one album, null for an item alone). An item not here and a circle are no pages.
     */
    static <T> List<Page<T>> viewerPages(final List<Section<T>> sections, final Predicate<T> viewable,
                                         final Function<T, Object> albumOf)
    {
        final List<T> here = new ArrayList<>();
        final Map<Object, Integer> counts = new HashMap<>();
        for (final Section<T> section : sections)
        {
            for (final T item : section.items)
            {
                if (viewable.test(item))
                {
                    here.add(item);
                    final Object album = albumOf.apply(item);
                    if (album != null)
                    {
                        final Integer was = counts.get(album);
                        counts.put(album, (was == null) ? 1 : was + 1);
                    }
                }
            }
        }
        final List<Page<T>> pages = new ArrayList<>(here.size());
        final Map<Object, Integer> placed = new HashMap<>();
        for (final T item : here)
        {
            final Object album = albumOf.apply(item);
            if (album == null)
            {
                pages.add(new Page<>(item, 0, 0));
                continue;
            }
            final Integer was = placed.get(album);
            final int place = (was == null) ? 1 : was + 1;
            placed.put(album, place);
            pages.add(new Page<>(item, place, counts.get(album)));
        }
        return pages;
    }

    /** What a tap does: by its kind once it is here; anything not here, and a circle, goes to its message. */
    static Tap tapOf(final Kind kind, final State state)
    {
        if (state != State.HERE)
        {
            return Tap.MESSAGE;
        }
        switch (kind)
        {
            case PHOTO:
            case VIDEO:
                return Tap.VIEW;
            case FILE:
                return Tap.OPEN;
            case VOICE:
                return Tap.PLAY;
            case CIRCLE:
            default:
                return Tap.MESSAGE;
        }
    }
}
