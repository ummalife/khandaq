package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.security.SecureRandom;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171; the cases are tools/forwards "tags", "lines" and
 * "files"): a forwarded file, photo, video, voice note, circle or album says whom it came from, as a forwarded text
 * does. Its line is a text right after it, the header a forward of a text of its row writes and the caption of a
 * picture or an album, tied to the file by the id the file goes with:
 * <ul>
 * <li>a single file goes with the forward tag ("KQF", version 1, a forward id, index 00), and its line to a person is
 * the msgV3 text whose id is the same tag with index FF;</li>
 * <li>an album sets flags bit 1 of its tag, and its caption is its line;</li>
 * <li>a circle sets flags bit 0 of its tag, whose bytes 12 to 19 are its forward id;</li>
 * <li>in a group, where a text goes with no id of the sender's, the line is the first text of the file's author dated
 * 0 to 5 s after it that opens with header lines, only for a file that says one follows.</li>
 * </ul>
 * Pure Java, no Android runtime.
 */
final class ForwardLine
{
    /** A tag is 32 bytes, in hex as the rows keep it. */
    static final int TAG_BYTES = 32;
    /** The index of the file in its forward tag. */
    static final int FILE = 0x00;
    /** The index of its line. */
    static final int LINE = 0xFF;
    /** How far after its file the line of a group's file may be dated (the caption's 5 s, tools/replies). */
    static final long LINE_MS = 5_000L;
    /** KHANDAQ (15.12.2026): the start of every forward tag in hex, "KQF" and version 1, as a query looks for one. */
    static final String TAG_PREFIX_HEX = "4B514601";

    private static final byte[] MAGIC = {0x4B, 0x51, 0x46};
    private static final byte[] ALBUM_MAGIC = {0x4B, 0x51, 0x41};
    private static final byte[] CIRCLE_MAGIC = {0x4B, 0x51, 0x56};
    private static final int VERSION = 1;
    private static final int ALBUM_FORWARDED = 0x02;
    private static final int CIRCLE_FORWARDED = 0x01;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int MAX_LINES = 64;
    /**
     * KHANDAQ (15.12.2026, docs/PUSH_PREVIEWS.md): the lines of the files and circles forwarded in this run, by forward
     * id: the wake of the file carries whom the line names and its words (fn, fc), as an album's item 0 carries its
     * caption (MediaAlbumSend).
     */
    private static final Map<String, String> LINES = Collections.synchronizedMap(
            new LinkedHashMap<String, String>()
            {
                @Override
                protected boolean removeEldestEntry(final Map.Entry<String, String> eldest)
                {
                    return size() > MAX_LINES;
                }
            });

    /** What an id says of a forward. */
    static final class Tag
    {
        /** "forward", "album", "circle" or "none". */
        final String kind;
        /** The forward id of a forward tag or of a circle forwarded, in upper-case hex; null for none. */
        @Nullable
        final String forwardId;
        /** The index of a forward tag or of an album tag; -1 for none. */
        final int index;
        /** Whether the file says a line follows. */
        final boolean forwarded;

        Tag(final String kind, @Nullable final String forwardId, final int index, final boolean forwarded)
        {
            this.kind = kind;
            this.forwardId = forwardId;
            this.index = index;
            this.forwarded = forwarded;
        }
    }

    private static final Tag NONE = new Tag("none", null, -1, false);

    private ForwardLine()
    {
    }

    /** A new forward id: 8 random bytes, never all zero. */
    static byte[] newForwardId()
    {
        final byte[] id = new byte[8];
        do
        {
            RANDOM.nextBytes(id);
        }
        while (allZero(id, 0, id.length));
        return id;
    }

    /** The forward tag of the file ({@link #FILE}) or of its line ({@link #LINE}), in upper-case hex. */
    static String tag(final byte[] forwardId, final int index)
    {
        final byte[] random = new byte[18];
        RANDOM.nextBytes(random);
        return tag(forwardId, index, random);
    }

    /** As above, with the 18 random bytes given. */
    static String tag(final byte[] forwardId, final int index, final byte[] random18)
    {
        if ((forwardId.length != 8) || allZero(forwardId, 0, 8) || ((index != FILE) && (index != LINE))
                || (random18.length != 18))
        {
            throw new IllegalArgumentException("a forward id of 8 bytes, never all zero, an index of 00 or FF");
        }
        final byte[] tag = new byte[TAG_BYTES];
        System.arraycopy(MAGIC, 0, tag, 0, 3);
        tag[3] = VERSION;
        System.arraycopy(forwardId, 0, tag, 4, 8);
        tag[12] = (byte) index;
        tag[13] = 0;
        System.arraycopy(random18, 0, tag, 14, 18);
        return hex(tag);
    }

    /** What {@code idHex}, the id a file or a text travels with, says of a forward. */
    static Tag read(@Nullable final String idHex)
    {
        final byte[] tag = bytes(idHex);
        if ((tag == null) || (tag.length != TAG_BYTES) || ((tag[3] & 0xFF) != VERSION))
        {
            return NONE;
        }
        if (starts(tag, MAGIC))
        {
            final int index = tag[12] & 0xFF;
            if (allZero(tag, 4, 12) || ((index != FILE) && (index != LINE)))
            {
                return NONE;
            }
            return new Tag("forward", hex(java.util.Arrays.copyOfRange(tag, 4, 12)), index, true);
        }
        if (starts(tag, ALBUM_MAGIC))
        {
            final int index = tag[12] & 0xFF;
            final int count = tag[13] & 0xFF;
            final int videos = tag[14] & 0xFF;
            if (allZero(tag, 4, 12) || (count < 2) || (count > 20) || (videos > count)
                    || !((index < count) || (index == 0xFF)))
            {
                return NONE;
            }
            return new Tag("album", null, index, (tag[15] & ALBUM_FORWARDED) != 0);
        }
        if (starts(tag, CIRCLE_MAGIC))
        {
            final long duration = ((tag[4] & 0xFFL) << 24) | ((tag[5] & 0xFFL) << 16) | ((tag[6] & 0xFFL) << 8)
                                  | (tag[7] & 0xFFL);
            final int side = ((tag[8] & 0xFF) << 8) | (tag[9] & 0xFF);
            if ((duration < 1000L) || (duration > 60000L) || (side < 1) || (side > 2160))
            {
                return NONE;
            }
            final boolean forwarded = (tag[10] & CIRCLE_FORWARDED) != 0;
            return new Tag("circle", forwarded ? hex(java.util.Arrays.copyOfRange(tag, 12, 20)) : null, -1,
                           forwarded);
        }
        return NONE;
    }

    /** KHANDAQ (15.12.2026, docs/PUSH_PREVIEWS.md): keeps {@code line} for the wake of the file of {@code forwardId}. */
    static void keepLine(final byte[] forwardId, @Nullable final String line)
    {
        if ((line != null) && (forwardId != null) && (forwardId.length == 8))
        {
            LINES.put(hex(forwardId), line);
        }
    }

    /**
     * The line kept for the file that goes with {@code fileIdHex}, the forward tag of a file or a circle forwarded,
     * in this run; null for any other id and for a line not kept.
     */
    @Nullable
    static String keptLineOf(@Nullable final String fileIdHex)
    {
        final Tag tag = read(fileIdHex);
        if ((tag.forwardId == null) || (tag.kind.equals("forward") && (tag.index != FILE)))
        {
            return null;
        }
        return LINES.get(tag.forwardId);
    }

    /** Whether a file that goes with {@code fileIdHex} says its line follows. */
    static boolean saysALineFollows(@Nullable final String fileIdHex)
    {
        final Tag tag = read(fileIdHex);
        return tag.forwarded && !(tag.kind.equals("forward") && (tag.index != FILE));
    }

    /**
     * Whether the text that goes with {@code textIdHex} is, to a person, the line of the file that goes with
     * {@code fileIdHex}: the forward tag of a line with the forward id of the file (a single file's or a circle's).
     */
    static boolean isLineOfPersonFile(@Nullable final String fileIdHex, @Nullable final String textIdHex)
    {
        final Tag file = read(fileIdHex);
        final Tag text = read(textIdHex);
        return file.forwarded && (file.forwardId != null) && text.kind.equals("forward") && (text.index == LINE)
               && file.forwardId.equals(text.forwardId);
    }

    /**
     * Whether a text of a group is the line of the file before it: the file says one follows, the text is the first of
     * its author, not private, dated 0 to {@link #LINE_MS} after the file, and opens with header lines.
     */
    static boolean isLineOfGroupFile(@Nullable final String fileIdHex, final long fileMs, final long textMs,
                                     @Nullable final String text)
    {
        if (!saysALineFollows(fileIdHex))
        {
            return false;
        }
        final long after = textMs - fileMs;
        return (after >= 0L) && (after <= LINE_MS) && (AirForward.ofLine(text) != null);
    }

    /** A row of a chat as the line of a file is looked for among them. */
    static final class Row
    {
        final boolean file;
        /** Its author: "me" or their key, as the chat keeps it. */
        final String author;
        /**
         * When it is dated here; a member's file when its offer came. A row whose time is not set (0) is given as
         * aside by the chat that maps it, so that no time "0 s apart" ties anything.
         */
        final long ms;
        /** The id it travels with, in hex; null for none. */
        @Nullable
        final String id;
        /** The words of a text; null for a file. */
        @Nullable
        final String text;
        /** A private message of a group, or a place: never a line. */
        final boolean aside;

        Row(final boolean file, final String author, final long ms, @Nullable final String id,
            @Nullable final String text, final boolean aside)
        {
            this.file = file;
            this.author = author;
            this.ms = ms;
            this.id = id;
            this.text = text;
            this.aside = aside;
        }
    }

    /**
     * The index in {@code rows} of the text that is the line of the file at {@code at}, -1 for none: to a person the
     * text of its author whose id is the forward tag of its line, wherever it stands; in a group the first text of its
     * author after it, not aside, when it is dated 0 to 5 s after the file and opens with header lines.
     */
    static int lineOf(final java.util.List<Row> rows, final int at, final boolean group)
    {
        final Row file = ((at < 0) || (at >= rows.size())) ? null : rows.get(at);
        if ((file == null) || !file.file || !saysALineFollows(file.id))
        {
            return -1;
        }
        if (!group)
        {
            for (int i = 0; i < rows.size(); i++)
            {
                final Row row = rows.get(i);
                if ((row != null) && !row.file && row.author.equals(file.author)
                        && isLineOfPersonFile(file.id, row.id))
                {
                    return i;
                }
            }
            return -1;
        }
        for (int i = at + 1; i < rows.size(); i++)
        {
            final Row row = rows.get(i);
            if ((row == null) || row.file || !row.author.equals(file.author) || row.aside)
            {
                continue;
            }
            return isLineOfGroupFile(file.id, file.ms, row.ms, row.text) ? i : -1;
        }
        return -1;
    }

    /**
     * The same for every row at once, in one pass each way: for each row of {@code rows}, the index of its line, -1 for
     * none (as {@link #lineOf} says of it).
     */
    static int[] linesOf(final java.util.List<Row> rows, final boolean group)
    {
        final int[] out = new int[rows.size()];
        java.util.Arrays.fill(out, -1);
        if (!group)
        {
            // The first line of each forward of each author, then the file of each finds its own.
            final java.util.Map<String, Integer> first = new java.util.HashMap<>();
            for (int i = 0; i < rows.size(); i++)
            {
                final Row row = rows.get(i);
                if ((row == null) || row.file)
                {
                    continue;
                }
                final Tag tag = read(row.id);
                if (tag.kind.equals("forward") && (tag.index == LINE))
                {
                    first.putIfAbsent(row.author + '\n' + tag.forwardId, i);
                }
            }
            for (int i = 0; i < rows.size(); i++)
            {
                final Row row = rows.get(i);
                if ((row == null) || !row.file || !saysALineFollows(row.id))
                {
                    continue;
                }
                final String forwardId = read(row.id).forwardId;
                final Integer line = (forwardId == null) ? null : first.get(row.author + '\n' + forwardId);
                out[i] = (line == null) ? -1 : line;
            }
            return out;
        }
        // From the end: the next text of each author that may be a line, for each file before it.
        final java.util.Map<String, Integer> next = new java.util.HashMap<>();
        for (int i = rows.size() - 1; i >= 0; i--)
        {
            final Row row = rows.get(i);
            if (row == null)
            {
                continue;
            }
            if (!row.file)
            {
                if (!row.aside)
                {
                    next.put(row.author, i);
                }
                continue;
            }
            final Integer text = next.get(row.author);
            if ((text != null) && isLineOfGroupFile(row.id, row.ms, rows.get(text).ms, rows.get(text).text))
            {
                out[i] = text;
            }
        }
        return out;
    }

    /**
     * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, Unread): of {@code unread}, the unread rows of a chat in
     * their order, how many are the line of a file among them that says a line follows on its own (the forward tag of a
     * file, a circle forwarded): each counts with its file, once. An album's line is its caption, which the album's
     * rule counts (MediaAlbum.countedUnread).
     */
    static int linesCountedWithTheirFiles(final java.util.List<Row> unread, final boolean group)
    {
        final int[] lines = linesOf(unread, group);
        int counted = 0;
        for (int i = 0; i < unread.size(); i++)
        {
            final Row row = unread.get(i);
            if ((row != null) && row.file && (lines[i] >= 0) && ForwardLineAlerts.saysALineFollows(read(row.id)))
            {
                counted++;
            }
        }
        return counted;
    }

    /** Whether {@code idHex}, the id a text travels with, is the forward tag of a line. */
    static boolean isLineTag(@Nullable final String idHex)
    {
        final Tag tag = read(idHex);
        return tag.kind.equals("forward") && (tag.index == LINE);
    }

    /**
     * Whether {@code idHex} is an id a text may go with as the sender chose it: an album's caption tag or the forward
     * tag of a line (MediaAlbum, section 2.2; docs/DESIGN-forward-multi.md 5.1).
     */
    static boolean isChosenTextId(@Nullable final String idHex)
    {
        return MediaAlbum.isTag(idHex, MediaAlbum.Where.TEXT) || isLineTag(idHex);
    }

    /** The circle tag {@code tagHex} forwarded: flags bit 0 set, {@code forwardId} as its bytes 12 to 19. */
    static String forwardedCircle(final String tagHex, final byte[] forwardId)
    {
        final byte[] tag = bytes(tagHex);
        if ((tag == null) || (tag.length != TAG_BYTES) || !starts(tag, CIRCLE_MAGIC) || (forwardId.length != 8))
        {
            return tagHex;
        }
        tag[10] = (byte) (tag[10] | CIRCLE_FORWARDED);
        System.arraycopy(forwardId, 0, tag, 12, 8);
        return hex(tag);
    }

    /** The album tag {@code tagHex} forwarded: flags bit 1 set (and bit 0, its caption being its line). */
    static String forwardedAlbum(final String tagHex)
    {
        final byte[] tag = bytes(tagHex);
        if ((tag == null) || (tag.length != TAG_BYTES) || !starts(tag, ALBUM_MAGIC))
        {
            return tagHex;
        }
        tag[15] = (byte) (tag[15] | ALBUM_FORWARDED | 0x01);
        return hex(tag);
    }

    // ---- bytes ----

    private static boolean starts(final byte[] tag, final byte[] magic)
    {
        return (tag[0] == magic[0]) && (tag[1] == magic[1]) && (tag[2] == magic[2]);
    }

    private static boolean allZero(final byte[] bytes, final int from, final int to)
    {
        for (int i = from; i < to; i++)
        {
            if (bytes[i] != 0)
            {
                return false;
            }
        }
        return true;
    }

    static String hex(final byte[] bytes)
    {
        final StringBuilder out = new StringBuilder(bytes.length * 2);
        for (final byte b : bytes)
        {
            out.append(String.format(Locale.ROOT, "%02X", b & 0xFF));
        }
        return out.toString();
    }

    @Nullable
    static byte[] bytes(@Nullable final String hex)
    {
        if ((hex == null) || ((hex.length() % 2) != 0))
        {
            return null;
        }
        final byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            final int high = Character.digit(hex.charAt(2 * i), 16);
            final int low = Character.digit(hex.charAt(2 * i + 1), 16);
            if ((high < 0) || (low < 0))
            {
                return null;
            }
            out[i] = (byte) ((high << 4) | low);
        }
        return out;
    }
}
