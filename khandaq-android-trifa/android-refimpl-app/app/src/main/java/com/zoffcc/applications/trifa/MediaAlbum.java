package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;

/**
 * KHANDAQ (owner task 4): media albums, the rules every client shares (DESIGN-media-albums.md, vectors in
 * media_album_vectors.py). Two to twenty photos and videos go as one album: each item is an ordinary file whose 32-byte
 * id is the album tag (section 2.1), and its caption, to a person, an ordinary text whose msgV3 id is the caption tag.
 * Nothing new goes on the wire and nothing is stored: an old client shows the files one by one and the caption as a
 * text, and the album is read back from the ids the rows keep. Pure Java, the twin of the desktop's Air::Album.
 */
final class MediaAlbum
{
    static final int TAG_BYTES = 32;
    static final int MIN_COUNT = 2;
    /**
     * KHANDAQ (task 14, 03.12.2026): 20, it was 10. The tag stays version 1: an older client shows an album of 11 to 20
     * one by one, as any item it cannot group (DESIGN-media-albums.md 2.1). The tag, the grid, a send and the picker
     * share it.
     */
    static final int MAX_COUNT = 20;
    /** From this many items the grid has rows of three and four squares (section 4.1). */
    private static final int ROWS_OF_FOUR_FROM = 11;
    /** An album whose rows have not moved this long is drawn for the items that are here (section 2.6). */
    static final long QUIET_MS = 90_000L;
    /** A group caption: the author's first plain text this long after item count - 1 (section 2.3). */
    static final long CAPTION_WINDOW_MS = 5_000L;
    /** One message: TOX_MSGV3_MAX_MESSAGE_LENGTH less the msgV3 trailer (section 6). */
    static final int CAPTION_MAX_BYTES = 1334;
    /** The grid of section 4.1 is laid out on a canvas this many units wide. */
    static final int CANVAS_WIDTH = 600;
    /** The rows a query for tagged ids finds (SQLite LIKE, case-insensitive for ASCII): "KQA" and version 1. */
    static final String TAG_PREFIX_LIKE = "4B514101%";

    private static final int MAGIC_K = 0x4B;
    private static final int MAGIC_Q = 0x51;
    private static final int MAGIC_A = 0x41;
    private static final int VERSION = 1;
    private static final int ALBUM_ID_AT = 4;
    private static final int ALBUM_ID_BYTES = 8;
    private static final int INDEX_AT = 12;
    private static final int COUNT_AT = 13;
    private static final int VIDEOS_AT = 14;
    private static final int FLAGS_AT = 15;
    private static final int RANDOM_BYTES = 16;
    private static final int CAPTION_INDEX = 0xFF;
    private static final int CAPTION_FLAG = 0x01;

    private MediaAlbum()
    {
    }

    // ---- the tag (section 2.1) ----

    /** Where an id was read: a tag is valid only in its place. */
    enum Where
    {
        /** The id of a file: the Tox file id between two people, the 32-byte id of a group file. */
        FILE,
        /** The msgV3 id of a text between two people. */
        TEXT
    }

    /** What a tag says. */
    static final class Tag
    {
        /** 16 lowercase hex. */
        final String albumId;
        /** 0 to count - 1 for an item; -1 for the caption. */
        final int index;
        final int count;
        final int videos;
        final boolean hasCaption;

        Tag(final String albumId, final int index, final int count, final int videos, final boolean hasCaption)
        {
            this.albumId = albumId;
            this.index = index;
            this.count = count;
            this.videos = videos;
            this.hasCaption = hasCaption;
        }

        boolean isCaption()
        {
            return index < 0;
        }

        /** Count, videos and the caption flag: what the first item of an album fixes. */
        boolean sameShape(final Tag other)
        {
            return (other != null) && (count == other.count) && (videos == other.videos)
                   && (hasCaption == other.hasCaption);
        }
    }

    /** The tag an id carries in its place, or null for an ordinary id. Hex in either case. */
    static Tag readTag(final String idHex, final Where where)
    {
        final byte[] id = unhex(idHex);
        if ((id == null) || (id.length != TAG_BYTES) || (u8(id, 0) != MAGIC_K) || (u8(id, 1) != MAGIC_Q)
            || (u8(id, 2) != MAGIC_A) || (u8(id, 3) != VERSION))
        {
            return null;
        }
        boolean zeroAlbum = true;
        for (int i = ALBUM_ID_AT; i < ALBUM_ID_AT + ALBUM_ID_BYTES; i++)
        {
            zeroAlbum &= (id[i] == 0);
        }
        final int index = u8(id, INDEX_AT);
        final int count = u8(id, COUNT_AT);
        final int videos = u8(id, VIDEOS_AT);
        if (zeroAlbum || (count < MIN_COUNT) || (count > MAX_COUNT) || (videos > count))
        {
            return null;
        }
        final boolean caption = (index == CAPTION_INDEX);
        if (caption ? (where != Where.TEXT) : ((index >= count) || (where != Where.FILE)))
        {
            return null;
        }
        // Bits 1 to 7 of the flags are 0 when sent and ignored when read.
        return new Tag(hex(id, ALBUM_ID_AT, ALBUM_ID_BYTES).toLowerCase(Locale.ROOT), caption ? -1 : index, count,
                       videos, (u8(id, FLAGS_AT) & CAPTION_FLAG) != 0);
    }

    /** True when the id is a tag in its place. */
    static boolean isTag(final String idHex, final Where where)
    {
        return readTag(idHex, where) != null;
    }

    /** The 64 uppercase hex of a tag; {@code index} -1 makes the caption tag. */
    static String makeTag(final String albumId, final int index, final int count, final int videos,
                          final boolean hasCaption, final byte[] random16)
    {
        final byte[] album = unhex(albumId);
        if ((album == null) || (album.length != ALBUM_ID_BYTES) || (random16 == null)
            || (random16.length != RANDOM_BYTES))
        {
            throw new IllegalArgumentException("album id of 8 bytes and 16 random bytes");
        }
        final byte[] id = new byte[TAG_BYTES];
        id[0] = (byte) MAGIC_K;
        id[1] = (byte) MAGIC_Q;
        id[2] = (byte) MAGIC_A;
        id[3] = (byte) VERSION;
        System.arraycopy(album, 0, id, ALBUM_ID_AT, ALBUM_ID_BYTES);
        id[INDEX_AT] = (byte) ((index < 0) ? CAPTION_INDEX : index);
        id[COUNT_AT] = (byte) count;
        id[VIDEOS_AT] = (byte) videos;
        id[FLAGS_AT] = (byte) (hasCaption ? CAPTION_FLAG : 0);
        System.arraycopy(random16, 0, id, TAG_BYTES - RANDOM_BYTES, RANDOM_BYTES);
        return hex(id, 0, TAG_BYTES);
    }

    /**
     * The length of a video as its badge says it: "0:04", "12:34", "1:02:03"; null when not known. A cell of an album
     * shows it over itself (QA 01.12), a video on its own over its preview (AirFileEntry.showLength).
     */
    static String videoLength(final long durationMs)
    {
        if (durationMs <= 0)
        {
            return null;
        }
        final long totalSec = durationMs / 1000;
        return (totalSec >= 3600)
               ? String.format(Locale.US, "%d:%02d:%02d", totalSec / 3600, (totalSec % 3600) / 60, totalSec % 60)
               : String.format(Locale.US, "%d:%02d", totalSec / 60, totalSec % 60);
    }

    /** A new album id: 8 random bytes, not all zero, as 16 lowercase hex. */
    static String newAlbumId(final Random random)
    {
        final byte[] id = new byte[ALBUM_ID_BYTES];
        boolean zero;
        do
        {
            random.nextBytes(id);
            zero = true;
            for (final byte b : id)
            {
                zero &= (b == 0);
            }
        }
        while (zero);
        return hex(id, 0, ALBUM_ID_BYTES).toLowerCase(Locale.ROOT);
    }

    // ---- the grid (section 4.1) ----

    /** The cells of n items on the 600-wide canvas, {x, y, w, h} each, in index order; empty outside 2..20. */
    static int[][] gridCells(final int n)
    {
        if (n == 2)
        {
            return new int[][]{{0, 0, 300, 300}, {300, 0, 300, 300}};
        }
        if (n == 3)
        {
            // One big square on the left, two small ones stacked on the right.
            return new int[][]{{0, 0, 400, 400}, {400, 0, 200, 200}, {400, 200, 200, 200}};
        }
        if ((n < 4) || (n > MAX_COUNT))
        {
            return new int[0][];
        }
        // 4 to 10: r rows, the first 3r - n of two cells, the others of three. KHANDAQ (task 14): 11 to 20, r rows,
        // the first 4r - n of three cells, the others of four.
        final int most = (n < ROWS_OF_FOUR_FROM) ? 3 : 4;
        final int rows = (n + most - 1) / most;
        final int narrower = most * rows - n;
        final int[][] cells = new int[n][];
        int at = 0;
        int y = 0;
        for (int row = 0; row < rows; row++)
        {
            final int across = (row < narrower) ? most - 1 : most;
            final int side = CANVAS_WIDTH / across;
            for (int column = 0; column < across; column++)
            {
                cells[at++] = new int[]{column * side, y, side, side};
            }
            y += side;
        }
        return cells;
    }

    /** The height of the canvas of n items; 0 outside 2..20. */
    static int canvasHeight(final int n)
    {
        int height = 0;
        for (final int[] cell : gridCells(n))
        {
            height = Math.max(height, cell[1] + cell[3]);
        }
        return height;
    }

    /** A canvas edge in pixels of a grid {@code width} wide: floor(u * W / 600 + 1/2). */
    static int edgeAt(final int units, final int width)
    {
        return (int) ((2L * units * width + CANVAS_WIDTH) / (2L * CANVAS_WIDTH));
    }

    /** The cells as drawn, in pixels. */
    static final class Drawn
    {
        /** {x, y, w, h} each, in index order. */
        final int[][] cells;
        final int height;

        Drawn(final int[][] cells, final int height)
        {
            this.cells = cells;
            this.height = height;
        }
    }

    /**
     * The cells of n items drawn {@code width} pixels wide, mirrored for a right-to-left layout: edges rounded, not
     * sizes, so neighbours meet without a seam; a side that touches another cell gives up 1, for a gap of 2 (the
     * desktop's gap, the vectors of section 7).
     */
    static Drawn drawnCells(final int n, final int width, final boolean mirrored)
    {
        return drawnCells(n, width, mirrored, 1, 1);
    }

    /**
     * As drawnCells, with the gap given as what a side that touches another cell gives up: {@code lead} on the
     * cell's leading and top sides, {@code trail} on its trailing and bottom sides (section 4.1: the phones give up 1
     * and 2, a gap of 3; the leading side is the right one when {@code mirrored}).
     */
    static Drawn drawnCells(final int n, final int width, final boolean mirrored, final int lead, final int trail)
    {
        return draw(gridCells(n), canvasHeight(n), width, mirrored, lead, trail);
    }

    /** The cells on a canvas {@code canvasHeight} high drawn {@code width} pixels wide, as drawnCells draws them. */
    private static Drawn draw(final int[][] units, final int canvasHeight, final int width, final boolean mirrored,
                              final int lead, final int trail)
    {
        // Mirrored, the leading side of a cell is its right one.
        final int onLeft = mirrored ? trail : lead;
        final int onRight = mirrored ? lead : trail;
        final int[][] drawn = new int[units.length][];
        for (int i = 0; i < units.length; i++)
        {
            final int[] cell = units[i];
            final int x = mirrored ? (CANVAS_WIDTH - cell[0] - cell[2]) : cell[0];
            final int y = cell[1];
            int left = edgeAt(x, width);
            int top = edgeAt(y, width);
            int right = edgeAt(x + cell[2], width);
            int bottom = edgeAt(y + cell[3], width);
            if (x > 0)
            {
                left += onLeft;
            }
            if (y > 0)
            {
                top += lead;
            }
            if (x + cell[2] < CANVAS_WIDTH)
            {
                right -= onRight;
            }
            if (y + cell[3] < canvasHeight)
            {
                bottom -= trail;
            }
            drawn[i] = new int[]{left, top, right - left, bottom - top};
        }
        return new Drawn(drawn, (units.length == 0) ? 0 : edgeAt(canvasHeight, width));
    }

    // ---- the shapes (section 4.3, task 14 part 2) ----

    /** The shape of a cell's picture is held from 1:2 to 2:1, in thousandths of its height. */
    static final int SHAPE_MIN = 500;
    static final int SHAPE_MAX = 2000;
    /** The cell alone in its row holds its shape to at least this: it is never taller than wide. */
    static final int SHAPE_ONE_MIN = 1000;

    /** a / b + 1/2, rounded down, in integers. */
    private static long halfUp(final long a, final long b)
    {
        return (2 * a + b) / (2 * b);
    }

    /**
     * The shape q of a picture {@code width} by {@code height} as it shows, upright: 1000 * width / height, half up,
     * held to SHAPE_MIN to SHAPE_MAX; 0 for a picture of no size.
     */
    static int shapeOf(final int width, final int height)
    {
        if ((width <= 0) || (height <= 0))
        {
            return 0;
        }
        return (int) Math.max(SHAPE_MIN, Math.min(SHAPE_MAX, halfUp(1000L * width, height)));
    }

    /**
     * How many cells each row of n items holds, top to bottom: one row of two; one and two; rows of two, then three,
     * up to 10; rows of three, then four, from 11. Empty outside 2..20.
     */
    static int[] rowsOf(final int n)
    {
        if ((n < MIN_COUNT) || (n > MAX_COUNT))
        {
            return new int[0];
        }
        if (n == 2)
        {
            return new int[]{2};
        }
        if (n == 3)
        {
            return new int[]{1, 2};
        }
        final int most = (n < ROWS_OF_FOUR_FROM) ? 3 : 4;
        final int rows = (n + most - 1) / most;
        final int fewer = most * rows - n;
        final int[] out = new int[rows];
        for (int row = 0; row < rows; row++)
        {
            out[row] = (row < fewer) ? most - 1 : most;
        }
        return out;
    }

    /** The cells of items laid out by their shapes, on the 600-wide canvas, and its height. */
    static final class Shaped
    {
        /** {x, y, w, h} each, in index order; empty when the shapes lay nothing out. */
        final int[][] cells;
        final int height;

        Shaped(final int[][] cells, final int height)
        {
            this.cells = cells;
            this.height = height;
        }
    }

    /**
     * The cells of items with these shapes in index order (section 4.3): the rows of section 4.1, each as high as its
     * shapes make it fill the width. Empty for a number outside 2..20 or a shape outside SHAPE_MIN to SHAPE_MAX.
     */
    static Shaped shapedCells(final int[] shapes)
    {
        final int[] rows = rowsOf((shapes == null) ? 0 : shapes.length);
        if (rows.length == 0)
        {
            return new Shaped(new int[0][], 0);
        }
        for (final int q : shapes)
        {
            if ((q < SHAPE_MIN) || (q > SHAPE_MAX))
            {
                return new Shaped(new int[0][], 0);
            }
        }
        final int[][] cells = new int[shapes.length][];
        int at = 0;
        int y = 0;
        for (final int across : rows)
        {
            long total = 0;
            for (int i = 0; i < across; i++)
            {
                // Alone in its row, never taller than it is wide.
                total += (across == 1) ? Math.max(SHAPE_ONE_MIN, shapes[at]) : shapes[at + i];
            }
            final int height = (int) halfUp(600_000L, total);
            int left = 0;
            long soFar = 0;
            for (int i = 0; i < across; i++)
            {
                soFar += (across == 1) ? total : shapes[at + i];
                final int right = (int) halfUp((long) CANVAS_WIDTH * soFar, total);
                cells[at + i] = new int[]{left, y, right - left, height};
                left = right;
            }
            at += across;
            y += height;
        }
        return new Shaped(cells, y);
    }

    /** As drawnCells, for the cells of items with these shapes (shapedCells). */
    static Drawn drawnShapedCells(final int[] shapes, final int width, final boolean mirrored)
    {
        return drawnShapedCells(shapes, width, mirrored, 1, 1);
    }

    /** As drawnShapedCells, with the gap of {@code lead} and {@code trail} (drawnCells). */
    static Drawn drawnShapedCells(final int[] shapes, final int width, final boolean mirrored, final int lead,
                                  final int trail)
    {
        final Shaped shaped = shapedCells(shapes);
        return draw(shaped.cells, shaped.height, width, mirrored, lead, trail);
    }

    /**
     * The grid of {@code count} cells as the album draws it (section 4.3): by {@code shapes} once there is one for
     * every cell, else by the count alone (section 4.1), as while a picture has not come; {@code shapes} may be null.
     */
    static Drawn drawnFor(final int count, final int[] shapes, final int width, final boolean mirrored)
    {
        return drawnFor(count, shapes, width, mirrored, 1, 1);
    }

    /** As drawnFor, with the gap of {@code lead} and {@code trail} (drawnCells); the phone's album draws so. */
    static Drawn drawnFor(final int count, final int[] shapes, final int width, final boolean mirrored, final int lead,
                          final int trail)
    {
        if ((shapes != null) && (shapes.length == count))
        {
            final Drawn shaped = drawnShapedCells(shapes, width, mirrored, lead, trail);
            if (shaped.cells.length == count)
            {
                return shaped;
            }
        }
        return drawnCells(count, width, mirrored, lead, trail);
    }

    /**
     * KHANDAQ (redesign v2, 17.12.2026; DESIGN-media-albums.md section 4.1): the phones' gap of {@code gap} pixels
     * (the kit's media gap) as {lead, trail}: the leading share 1 of its 3 parts rounded, at least 1, the trailing
     * share the rest; {1, 2} for a gap of 3.
     */
    static int[] phoneGap(final int gap)
    {
        final int lead = Math.max(1, Math.round(gap / 3f));
        return new int[]{lead, Math.max(0, gap - lead)};
    }

    // ---- sending (sections 2.5 and 6) ----

    /** The names the items go with: a later one that repeats an earlier (in any case) gets _2, _3 before its extension. */
    static List<String> distinctNames(final List<String> names)
    {
        final Set<String> taken = new HashSet<>();
        final List<String> out = new ArrayList<>(names.size());
        for (final String name : names)
        {
            final String given = (name == null) ? "" : name;
            final int dot = given.lastIndexOf('.');
            final String stem = (dot > 0) ? given.substring(0, dot) : given;
            final String extension = (dot > 0) ? given.substring(dot) : "";
            String shown = given;
            for (int suffix = 2; taken.contains(shown.toLowerCase(Locale.ROOT)); suffix++)
            {
                shown = stem + "_" + suffix + extension;
            }
            taken.add(shown.toLowerCase(Locale.ROOT));
            out.add(shown);
        }
        return out;
    }

    /** Whether a caption fits one message: at most 1334 bytes of UTF-8. */
    static boolean captionFits(final String caption)
    {
        return (caption == null) || (caption.getBytes(StandardCharsets.UTF_8).length <= CAPTION_MAX_BYTES);
    }

    /** What a send of an album writes: the ids of its items in index order, of its caption, and their names. */
    static final class Plan
    {
        final String albumId;
        final int count;
        final int videos;
        final boolean hasCaption;
        final List<String> itemIds;
        /** Null without a caption. */
        final String captionId;
        final List<String> names;

        Plan(final String albumId, final int count, final int videos, final boolean hasCaption,
             final List<String> itemIds, final String captionId, final List<String> names)
        {
            this.albumId = albumId;
            this.count = count;
            this.videos = videos;
            this.hasCaption = hasCaption;
            this.itemIds = Collections.unmodifiableList(itemIds);
            this.captionId = captionId;
            this.names = Collections.unmodifiableList(names);
        }
    }

    /**
     * The album of a send, or null when its items go as files of their own: fewer than 2 or more than 20, or not all
     * photos and videos ({@code kinds}: true for a video, false for a photo, null for anything else).
     */
    static Plan plan(final List<String> names, final List<Boolean> kinds, final String caption, final Random random)
    {
        if ((names == null) || (kinds == null) || (names.size() != kinds.size()) || (names.size() < MIN_COUNT)
            || (names.size() > MAX_COUNT) || kinds.contains(null))
        {
            return null;
        }
        final String albumId = newAlbumId(random);
        final int count = names.size();
        int videos = 0;
        for (final Boolean video : kinds)
        {
            videos += video ? 1 : 0;
        }
        final boolean hasCaption = (caption != null) && !caption.trim().isEmpty();
        final List<String> itemIds = new ArrayList<>(count);
        for (int index = 0; index < count; index++)
        {
            itemIds.add(makeTag(albumId, index, count, videos, hasCaption, randomBytes(random)));
        }
        final String captionId = hasCaption ? makeTag(albumId, -1, count, videos, true, randomBytes(random)) : null;
        return new Plan(albumId, count, videos, hasCaption, itemIds, captionId, distinctNames(names));
    }

    // ---- receiving (section 2.6) ----

    /** A row of a chat as assemble reads it. */
    static final class Row
    {
        /** The row's place in the chat (its database id). */
        final long n;
        final boolean file;
        /** The author: the contact or ourselves between two people, the member's key in a group. */
        final String author;
        /** The file id of a file, the msgV3 id of a text between two people; may be null. */
        final String id;
        final long timeMs;
        /** A text of a group that may be a caption: not private, not a place. */
        final boolean plain;
        /** When anything of it last moved (an offer, a chunk, an end), or -1. */
        final long movedMs;

        Row(final long n, final boolean file, final String author, final String id, final long timeMs,
            final boolean plain, final long movedMs)
        {
            this.n = n;
            this.file = file;
            this.author = (author == null) ? "" : author;
            this.id = id;
            this.timeMs = timeMs;
            this.plain = plain;
            this.movedMs = movedMs;
        }
    }

    /** One album as drawn. */
    static final class Grid
    {
        /** The row it stands at: its earliest item. */
        final long anchor;
        final Tag shape;
        final String author;
        /** The rows of the cells drawn, in index order; -1 for an empty cell while the album still moves. */
        final List<Long> cells;
        /** The rows of its items by index, -1 for an item that is not here. */
        final List<Long> items;
        /** The row of its caption, or -1. */
        final long caption;
        /** Rows that repeat an item: drawn by nobody. */
        final List<Long> copies;

        Grid(final long anchor, final Tag shape, final String author, final List<Long> cells, final List<Long> items,
             final long caption, final List<Long> copies)
        {
            this.anchor = anchor;
            this.shape = shape;
            this.author = author;
            this.cells = Collections.unmodifiableList(cells);
            this.items = Collections.unmodifiableList(items);
            this.caption = caption;
            this.copies = Collections.unmodifiableList(copies);
        }

        /** The rows of the album: its items, its caption and the copies. */
        List<Long> rows()
        {
            final List<Long> all = new ArrayList<>();
            for (final long row : items)
            {
                if (row >= 0)
                {
                    all.add(row);
                }
            }
            if (caption >= 0)
            {
                all.add(caption);
            }
            all.addAll(copies);
            return all;
        }

        /** The row of item 0, or the earliest item here when item 0 is not: what the album's actions anchor on. */
        long firstItem()
        {
            for (final long row : items)
            {
                if (row >= 0)
                {
                    return row;
                }
            }
            return anchor;
        }
    }

    /** The albums of a chat. */
    static final class Assembly
    {
        /** By anchor. */
        final List<Grid> grids;
        /** The rows no entry draws: the items after the anchor, the copies and the captions. Sorted. */
        final List<Long> hidden;
        /** When the earliest album that waits for items with empty cells is drawn without them; -1 for none. */
        final long quietAtMs;

        Assembly(final List<Grid> grids, final List<Long> hidden, final long quietAtMs)
        {
            this.grids = Collections.unmodifiableList(grids);
            this.hidden = Collections.unmodifiableList(hidden);
            this.quietAtMs = quietAtMs;
        }

        static final Assembly NONE = new Assembly(new ArrayList<Grid>(), new ArrayList<Long>(), -1L);

        /** The album standing at {@code row}, or null. */
        Grid gridAt(final long row)
        {
            for (final Grid grid : grids)
            {
                if (grid.anchor == row)
                {
                    return grid;
                }
            }
            return null;
        }

        /** The album {@code row} belongs to (an item, its caption or a copy), or null. */
        Grid gridOf(final long row)
        {
            for (final Grid grid : grids)
            {
                if ((grid.anchor == row) || (grid.caption == row) || grid.items.contains(row)
                    || grid.copies.contains(row))
                {
                    return grid;
                }
            }
            return null;
        }

        boolean isHidden(final long row)
        {
            return Collections.binarySearch(hidden, row) >= 0;
        }
    }

    /** An album as assemble gathers it. */
    private static final class Gathered
    {
        final String author;
        final Tag shape;
        final TreeMap<Integer, Integer> items = new TreeMap<>();
        final List<Integer> copies = new ArrayList<>();
        int caption = -1;

        Gathered(final String author, final Tag shape)
        {
            this.author = author;
            this.shape = shape;
        }
    }

    private static boolean earlier(final Row a, final Row b)
    {
        return (a.timeMs < b.timeMs) || ((a.timeMs == b.timeMs) && (a.n < b.n));
    }

    private static int earliestItem(final Gathered album, final List<Row> rows)
    {
        int best = -1;
        for (final int at : album.items.values())
        {
            if ((best < 0) || earlier(rows.get(at), rows.get(best)))
            {
                best = at;
            }
        }
        return best;
    }

    /**
     * The albums of one chat's rows, at {@code nowMs}: cells by index, copies hidden, the caption by its tag between
     * two people or by the rule of section 2.3 in a group, empty cells while anything of the album moved in the last
     * 90 s, and no grid for one item.
     */
    static Assembly assemble(final boolean personChat, final long nowMs, final List<Row> rows)
    {
        final Map<String, Integer> albumOf = new HashMap<>();
        final List<Gathered> albums = new ArrayList<>();
        for (int at = 0; at < rows.size(); at++)
        {
            final Row row = rows.get(at);
            final Tag tag = row.file ? readTag(row.id, Where.FILE) : null;
            if (tag == null)
            {
                continue;
            }
            final String key = row.author + "|" + tag.albumId;
            Integer found = albumOf.get(key);
            if (found == null)
            {
                found = albums.size();
                albumOf.put(key, found);
                albums.add(new Gathered(row.author, tag));
            }
            final Gathered album = albums.get(found);
            if (!album.shape.sameShape(tag))
            {
                // It says otherwise than the first item: shown on its own.
                continue;
            }
            final Integer held = album.items.get(tag.index);
            if (held == null)
            {
                album.items.put(tag.index, at);
            }
            else if (rows.get(held).id.equalsIgnoreCase(row.id))
            {
                // The same item again: one item, its copy drawn by nobody.
                album.copies.add(at);
            }
            // Another id on a held index is shown on its own.
        }

        final Set<Integer> taken = new HashSet<>();
        if (personChat)
        {
            for (int at = 0; at < rows.size(); at++)
            {
                final Row row = rows.get(at);
                final Tag tag = row.file ? null : readTag(row.id, Where.TEXT);
                if (tag == null)
                {
                    continue;
                }
                final Integer found = albumOf.get(row.author + "|" + tag.albumId);
                // Until an item of its album is here, it is an ordinary text.
                if ((found != null) && (albums.get(found).caption < 0))
                {
                    albums.get(found).caption = at;
                    taken.add(at);
                }
            }
        }
        else
        {
            final List<Integer> byAnchor = new ArrayList<>();
            for (int i = 0; i < albums.size(); i++)
            {
                byAnchor.add(i);
            }
            Collections.sort(byAnchor, (a, b) -> {
                final Row ra = rows.get(earliestItem(albums.get(a), rows));
                final Row rb = rows.get(earliestItem(albums.get(b), rows));
                return earlier(ra, rb) ? -1 : (earlier(rb, ra) ? 1 : 0);
            });
            for (final int i : byAnchor)
            {
                final Gathered album = albums.get(i);
                final Integer last = album.items.get(album.shape.count - 1);
                if (!album.shape.hasCaption || (last == null))
                {
                    continue;
                }
                final Row lastRow = rows.get(last);
                int best = -1;
                for (int at = 0; at < rows.size(); at++)
                {
                    final Row row = rows.get(at);
                    final long apart = row.timeMs - lastRow.timeMs;
                    if (row.file || !row.plain || !row.author.equals(album.author) || taken.contains(at)
                        || (apart < 0) || (apart > CAPTION_WINDOW_MS))
                    {
                        continue;
                    }
                    if ((best < 0) || earlier(row, rows.get(best)))
                    {
                        best = at;
                    }
                }
                if (best >= 0)
                {
                    album.caption = best;
                    taken.add(best);
                }
            }
        }

        final List<Grid> grids = new ArrayList<>();
        final Set<Long> hidden = new HashSet<>();
        long quietAtMs = -1L;
        for (final Gathered album : albums)
        {
            long quietAt = -1L;
            final List<Integer> moved = new ArrayList<>(album.items.values());
            moved.addAll(album.copies);
            for (final int at : moved)
            {
                final long movedMs = rows.get(at).movedMs;
                if ((movedMs >= 0) && (nowMs - movedMs < QUIET_MS))
                {
                    quietAt = Math.max(quietAt, movedMs + QUIET_MS);
                }
            }
            final List<Long> copies = new ArrayList<>();
            for (final int at : album.copies)
            {
                hidden.add(rows.get(at).n);
                copies.add(rows.get(at).n);
            }
            final boolean moving = quietAt >= 0;
            final boolean whole = album.items.size() == album.shape.count;
            final List<Long> items = new ArrayList<>();
            final List<Long> cells = new ArrayList<>();
            for (int index = 0; index < album.shape.count; index++)
            {
                final Integer held = album.items.get(index);
                final long row = (held == null) ? -1L : rows.get(held).n;
                items.add(row);
                if ((row >= 0) || (moving && !whole))
                {
                    cells.add(row);
                }
            }
            if (moving && !whole && ((quietAtMs < 0) || (quietAt < quietAtMs)))
            {
                quietAtMs = quietAt;
            }
            if (cells.size() < MIN_COUNT)
            {
                // One item left: a photo with its caption, as today.
                continue;
            }
            final int anchor = earliestItem(album, rows);
            final long caption = (album.caption >= 0) ? rows.get(album.caption).n : -1L;
            for (final int at : album.items.values())
            {
                if (at != anchor)
                {
                    hidden.add(rows.get(at).n);
                }
            }
            if (caption >= 0)
            {
                hidden.add(caption);
            }
            grids.add(new Grid(rows.get(anchor).n, album.shape, album.author, cells, items, caption, copies));
        }
        Collections.sort(grids, (a, b) -> Long.compare(a.anchor, b.anchor));
        final List<Long> hiddenSorted = new ArrayList<>(hidden);
        Collections.sort(hiddenSorted);
        return new Assembly(grids, hiddenSorted, quietAtMs);
    }

    // ---- reactions and unread (sections 5.4 and 5.5) ----

    /**
     * The reactions of an album: those of all its items and of its caption together, one entry per emoji in the order
     * first seen, each person once per emoji. The stored form, [{"e": emoji, "p": [actors]}]; null when there are none.
     * KHANDAQ (MSG-46): and, last, the times the rows keep (HelperMessageReaction: "t", the newest packet's, and "s",
     * when a reaction was given), each person's from the first row that keeps one, for the list of who reacted.
     */
    static String mergedReactions(final List<String> reactionsJson)
    {
        final Map<String, List<String>> merged = new LinkedHashMap<>();
        final JsonObject sent = new JsonObject();
        final JsonObject given = new JsonObject();
        for (final String json : reactionsJson)
        {
            if ((json == null) || json.trim().isEmpty())
            {
                continue;
            }
            final JsonElement parsed;
            try
            {
                parsed = JsonParser.parseString(json);
            }
            catch (RuntimeException e)
            {
                continue;
            }
            if (!parsed.isJsonArray())
            {
                continue;
            }
            for (final JsonElement entry : parsed.getAsJsonArray())
            {
                if (!entry.isJsonObject())
                {
                    continue;
                }
                final JsonObject object = entry.getAsJsonObject();
                if (object.has("t") && object.get("t").isJsonObject())
                {
                    firstTimes(object.getAsJsonObject("t"), sent);
                    if (object.has("s") && object.get("s").isJsonObject())
                    {
                        firstTimes(object.getAsJsonObject("s"), given);
                    }
                    continue;
                }
                final JsonElement emoji = object.get("e");
                final JsonElement actors = object.get("p");
                if ((emoji == null) || !emoji.isJsonPrimitive() || (actors == null) || !actors.isJsonArray())
                {
                    continue;
                }
                final List<String> people = merged.computeIfAbsent(emoji.getAsString(), e -> new ArrayList<>());
                for (final JsonElement actor : actors.getAsJsonArray())
                {
                    if (actor.isJsonPrimitive() && !people.contains(actor.getAsString()))
                    {
                        people.add(actor.getAsString());
                    }
                }
            }
        }
        final JsonArray out = new JsonArray();
        for (final Map.Entry<String, List<String>> entry : merged.entrySet())
        {
            if (entry.getValue().isEmpty())
            {
                continue;
            }
            final JsonObject object = new JsonObject();
            object.addProperty("e", entry.getKey());
            final JsonArray people = new JsonArray();
            for (final String actor : entry.getValue())
            {
                people.add(actor);
            }
            object.add("p", people);
            out.add(object);
        }
        if ((out.size() > 0) && ((sent.size() > 0) || (given.size() > 0)))
        {
            final JsonObject times = new JsonObject();
            times.addProperty("e", "");
            times.add("p", new JsonArray());
            times.add("t", sent);
            if (given.size() > 0)
            {
                times.add("s", given);
            }
            out.add(times);
        }
        return (out.size() == 0) ? null : out.toString();
    }

    /** KHANDAQ (MSG-46): the times of {@code times} into {@code into}, of each person not there yet. */
    private static void firstTimes(final JsonObject times, final JsonObject into)
    {
        for (final Map.Entry<String, JsonElement> time : times.entrySet())
        {
            if (!into.has(time.getKey()) && time.getValue().isJsonPrimitive())
            {
                into.add(time.getKey(), time.getValue());
            }
        }
    }

    /**
     * How many of a chat's unread messages are counted, an album with its caption once: {@code total} unread rows less
     * the rows of {@code unread} (the unread rows that may be of an album) that the albums assembled from them hide.
     */
    static int countedUnread(final int total, final boolean personChat, final List<Row> unread)
    {
        if ((unread == null) || unread.isEmpty())
        {
            return total;
        }
        // Every unread row is counted as here for good: a row that waits for more does not count twice later.
        final Assembly assembly = assemble(personChat, Long.MAX_VALUE / 2, unread);
        return Math.max(0, total - assembly.hidden.size());
    }

    // ---- the progress of the whole album (section 1.2, task 14) ----

    /** KHANDAQ (task 14, 03.12.2026): what an item of an album does now, as the progress of the album counts it. */
    enum Move
    {
        /** Its row is not here yet, or it neither moves nor waits (a file of theirs offered and not accepted). */
        NOTHING,
        /** Ours, waiting for its turn to go: it counts as going, with none of its bytes. */
        WAITS,
        /** It goes or comes: {@code moved} of its {@code size} bytes. */
        MOVES,
        /** It went or came whole. */
        WHOLE,
        /** It broke or was cancelled. */
        FAILED
    }

    /** KHANDAQ (task 14): one item of an album, for {@link #progressOf}. */
    static final class ItemMove
    {
        final Move move;
        final long size;
        final long moved;

        ItemMove(final Move move, final long size, final long moved)
        {
            this.move = (move == null) ? Move.NOTHING : move;
            this.size = size;
            this.moved = moved;
        }
    }

    /** KHANDAQ (task 14): what the progress over the bottom of an album says (section 1.2). */
    static final class Progress
    {
        enum Says
        {
            /** Nothing moves and nothing of ours failed. */
            NOTHING,
            /** Ours, while an item goes or waits to go: "Sending: whole of count, percent%". */
            SENDING,
            /** Theirs, while an item comes: "Received: whole of count". */
            RECEIVED,
            /** Ours, once nothing goes and items failed: "Not sent: failed". */
            NOT_SENT
        }

        Says says = Says.NOTHING;
        /** The items that went or came whole. */
        int whole;
        int count;
        /** Ours: the bytes that went of the bytes of all its items here, in percent, rounded down. */
        int percent;
        /** The items that broke or were cancelled. */
        int failed;
    }

    /**
     * KHANDAQ (task 14, 03.12.2026, section 1.2): the progress of an album of {@code count} items from what its items
     * do, the twin of the desktop's Air::Album::progressOf. The bytes are those of every item counted, a sample past
     * its size taken as its size.
     */
    static Progress progressOf(final boolean ours, final int count, final List<ItemMove> items)
    {
        final Progress progress = new Progress();
        progress.count = count;
        boolean moving = false;
        long bytes = 0L;
        long moved = 0L;
        for (final ItemMove item : (items == null) ? Collections.<ItemMove>emptyList() : items)
        {
            if ((item == null) || (item.move == Move.NOTHING))
            {
                continue;
            }
            final long size = Math.max(0L, item.size);
            bytes += size;
            switch (item.move)
            {
                case WHOLE:
                    progress.whole++;
                    moved += size;
                    break;
                case FAILED:
                    progress.failed++;
                    break;
                case WAITS:
                    // Ours waits for its turn; theirs waits for nothing that moves.
                    moving = moving || ours;
                    break;
                case MOVES:
                    moving = true;
                    moved += Math.max(0L, Math.min(item.moved, size));
                    break;
                default:
                    break;
            }
        }
        if (moving)
        {
            progress.says = ours ? Progress.Says.SENDING : Progress.Says.RECEIVED;
            progress.percent = (bytes > 0L) ? (int) (moved * 100L / bytes) : 0;
        }
        else if (ours && (progress.failed > 0))
        {
            progress.says = Progress.Says.NOT_SENT;
        }
        return progress;
    }

    // ---- words (sections 1.5 and 5.5) ----

    /** The words of an album in the language shown. */
    interface Words
    {
        /** "5 photos". */
        String photos(int n);

        /** "2 videos". */
        String videos(int n);

        /** "3 photos, 2 videos". */
        String photosAndVideos(String photos, String videos);

        /** "Album: 5 photos". */
        String album(String holds);
    }

    /** The English words, as the vectors give them. */
    static final Words ENGLISH = new Words()
    {
        @Override
        public String photos(final int n)
        {
            return n + ((n == 1) ? " photo" : " photos");
        }

        @Override
        public String videos(final int n)
        {
            return n + ((n == 1) ? " video" : " videos");
        }

        @Override
        public String photosAndVideos(final String photos, final String videos)
        {
            return photos + ", " + videos;
        }

        @Override
        public String album(final String holds)
        {
            return "Album: " + holds;
        }
    };

    /** What an album holds: "5 photos", "4 videos", "3 photos, 2 videos" (videos from the tag, the rest photos). */
    static String holdsText(final int count, final int videos, final Words words)
    {
        final int photos = Math.max(0, count - videos);
        if (videos <= 0)
        {
            return words.photos(photos);
        }
        if (photos == 0)
        {
            return words.videos(videos);
        }
        return words.photosAndVideos(words.photos(photos), words.videos(videos));
    }

    /**
     * QA 01.12: what TalkBack says of an album: its author (in a group), its time, "Album: 4 photos, 1 video" as the
     * list of chats says it, and its caption, by the separator of the language ({@code join}). The entry it stands on
     * said its first photo only.
     */
    static String spoken(final String author, final CharSequence time, final int count, final int videos,
                         final String caption, final Words words, final SpokenJoin join)
    {
        final StringBuilder said = new StringBuilder();
        for (final CharSequence part : new CharSequence[]{author, time, albumText(count, videos, words), caption})
        {
            if ((part == null) || part.toString().trim().isEmpty())
            {
                continue;
            }
            if (said.length() > 0)
            {
                said.append(join.parts);
            }
            said.append(part);
        }
        return said.toString();
    }

    /** "Album: 5 photos": the list of chats, a reply's quote. */
    static String albumText(final int count, final int videos, final Words words)
    {
        return words.album(holdsText(count, videos, words));
    }

    /** The body of an album's notification: a camera, a clapper board for videos alone; the caption on the next line. */
    static String alertText(final int count, final int videos, final String caption, final Words words)
    {
        final String mark = (videos >= count) ? "🎬" : "📷";
        final String body = mark + " " + albumText(count, videos, words);
        return ((caption == null) || caption.trim().isEmpty()) ? body : body + "\n" + caption;
    }

    // ---- alerts (section 5.5) ----

    /**
     * One notification per album. Fed with every row as it comes, it says whether the row is of an album, of which,
     * and its caption once known; the first row of an album alerts, the later ones only bring the notification up to
     * date. In memory, as long as a push preview's event key is remembered (PushPreviewSeen).
     */
    static final class AlertGate
    {
        static final long FORGET_MS = 30L * 60L * 1000L;

        /** What the gate says of a row. */
        static final class Verdict
        {
            static final Verdict NONE = new Verdict(false, false, null, 0, 0, null);

            /** The row is of an album. */
            final boolean album;
            /** The row is the album's first: it alerts. */
            final boolean alerts;
            final String albumId;
            final int count;
            final int videos;
            /** The caption, when known; null otherwise. */
            final String caption;

            Verdict(final boolean album, final boolean alerts, final String albumId, final int count,
                    final int videos, final String caption)
            {
                this.album = album;
                this.alerts = alerts;
                this.albumId = albumId;
                this.count = count;
                this.videos = videos;
                this.caption = caption;
            }
        }

        private static final class Seen
        {
            final String chat;
            final String author;
            final Tag shape;
            final String alerted;
            long lastMs;
            long lastItemMs = -1L;
            boolean captionTaken;
            String caption;

            Seen(final String chat, final String author, final Tag shape, final String alerted)
            {
                this.chat = chat;
                this.author = author;
                this.shape = shape;
                this.alerted = alerted;
            }
        }

        private final Map<String, Seen> albums = new LinkedHashMap<>();

        private void forget(final long nowMs)
        {
            final Iterator<Seen> it = albums.values().iterator();
            while (it.hasNext())
            {
                if (nowMs - it.next().lastMs > FORGET_MS)
                {
                    it.remove();
                }
            }
        }

        private static String key(final String chat, final String author, final String albumId)
        {
            return lower(chat) + "|" + lower(author) + "|" + albumId;
        }

        private static Verdict verdict(final Seen seen, final boolean alerts)
        {
            return new Verdict(true, alerts, seen.shape.albumId, seen.shape.count, seen.shape.videos, seen.caption);
        }

        /** A file came: an item of an album, or an ordinary file (also one whose tag says otherwise than the first). */
        synchronized Verdict file(final String chat, final String author, final String idHex, final long nowMs)
        {
            forget(nowMs);
            final Tag tag = readTag(idHex, Where.FILE);
            if (tag == null)
            {
                return Verdict.NONE;
            }
            final String key = key(chat, author, tag.albumId);
            Seen seen = albums.get(key);
            if (seen == null)
            {
                seen = new Seen(lower(chat), lower(author), tag, upper(idHex));
                albums.put(key, seen);
            }
            else if (!seen.shape.sameShape(tag))
            {
                return Verdict.NONE;
            }
            seen.lastMs = nowMs;
            if ((tag.index == tag.count - 1) && (seen.lastItemMs < 0))
            {
                seen.lastItemMs = nowMs;
            }
            return verdict(seen, seen.alerted.equals(upper(idHex)));
        }

        /** A text between two people: the caption of an album by its tag, which may come before the items. */
        synchronized Verdict personText(final String chat, final String author, final String wireIdHex,
                                        final String words, final long nowMs)
        {
            forget(nowMs);
            final Tag tag = readTag(wireIdHex, Where.TEXT);
            if (tag == null)
            {
                return Verdict.NONE;
            }
            final String key = key(chat, author, tag.albumId);
            Seen seen = albums.get(key);
            if (seen == null)
            {
                // The caption came first: it alerts for the album, its words after it.
                seen = new Seen(lower(chat), lower(author), tag, upper(wireIdHex));
                albums.put(key, seen);
            }
            seen.lastMs = nowMs;
            seen.captionTaken = true;
            seen.caption = words;
            return verdict(seen, seen.alerted.equals(upper(wireIdHex)));
        }

        /**
         * A text in a group: the caption of the author's album whose item count - 1 came at most 5 s before, when the
         * album has one and has not taken it; an ordinary text otherwise.
         */
        synchronized Verdict groupText(final String chat, final String author, final boolean plain,
                                       final String words, final long nowMs)
        {
            forget(nowMs);
            if (!plain)
            {
                return Verdict.NONE;
            }
            Seen taken = null;
            for (final Seen seen : albums.values())
            {
                final long apart = nowMs - seen.lastItemMs;
                if (!seen.chat.equals(lower(chat)) || !seen.author.equals(lower(author)) || !seen.shape.hasCaption
                    || seen.captionTaken || (seen.lastItemMs < 0) || (apart < 0) || (apart > CAPTION_WINDOW_MS))
                {
                    continue;
                }
                // The album whose last item came last, if two wait for their captions at once.
                if ((taken == null) || (seen.lastItemMs > taken.lastItemMs))
                {
                    taken = seen;
                }
            }
            if (taken == null)
            {
                return Verdict.NONE;
            }
            taken.captionTaken = true;
            taken.caption = words;
            taken.lastMs = nowMs;
            return verdict(taken, false);
        }

        synchronized void clear()
        {
            albums.clear();
        }
    }

    // ---- hex ----

    private static int u8(final byte[] bytes, final int at)
    {
        return bytes[at] & 0xFF;
    }

    private static byte[] randomBytes(final Random random)
    {
        final byte[] bytes = new byte[RANDOM_BYTES];
        random.nextBytes(bytes);
        return bytes;
    }

    /** The bytes of a hex string in either case, or null when it is not one. */
    static byte[] unhex(final String hex)
    {
        if ((hex == null) || ((hex.length() & 1) != 0))
        {
            return null;
        }
        final byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            final int hi = Character.digit(hex.charAt(2 * i), 16);
            final int lo = Character.digit(hex.charAt(2 * i + 1), 16);
            if ((hi < 0) || (lo < 0))
            {
                return null;
            }
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    private static String hex(final byte[] bytes, final int from, final int length)
    {
        final StringBuilder out = new StringBuilder(length * 2);
        for (int i = from; i < from + length; i++)
        {
            out.append(Character.toUpperCase(Character.forDigit((bytes[i] >> 4) & 0xF, 16)));
            out.append(Character.toUpperCase(Character.forDigit(bytes[i] & 0xF, 16)));
        }
        return out.toString();
    }

    private static String lower(final String s)
    {
        return (s == null) ? "" : s.toLowerCase(Locale.ROOT);
    }

    private static String upper(final String s)
    {
        return (s == null) ? "" : s.toUpperCase(Locale.ROOT);
    }
}
