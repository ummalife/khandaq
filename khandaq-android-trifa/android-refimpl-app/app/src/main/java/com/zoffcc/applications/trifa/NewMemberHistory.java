package com.zoffcc.applications.trifa;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * KHANDAQ (inbox #137): the history a new member of a group gets when its founder allows it, the one rule of every
 * Khandaq client (docs/DESIGN-history-new-members.md; its cases, tools/history/new_member_history_vectors.json, are
 * read by NewMemberHistoryTest).
 *
 * <p>Pure: the packets of section 4 and the choices of sections 1 to 3 and 5. What toxcore, the database and the
 * battery say comes in from NewMemberHistoryServer and NewMemberHistoryClient.
 */
final class NewMemberHistory
{
    static final byte[] MAGIC = {0x66, 0x77, (byte) 0x88, 0x11, 0x34, 0x35};
    static final byte VERSION = 0x02;
    static final byte PKT_REQUEST = 0x60;
    static final byte PKT_ANSWER = 0x61;
    static final byte PKT_PREVIEW = 0x62;
    static final byte PKT_VOICE = 0x63;
    static final byte PKT_PART = 0x64;
    static final byte PKT_END = 0x65;
    static final byte PKT_SETTING = 0x66;

    static final int REQUEST_SIZE = 32;
    static final int ANSWER_SIZE = 27;
    static final int PREVIEW_HEADER = 376;
    static final int VOICE_SIZE = 402;
    static final int PART_HEADER = 46;
    static final int END_SIZE = 23;
    static final int SETTING_SIZE = 9;

    static final long WINDOW_SECONDS = 604_800L;
    static final int MOST_ROWS = 500;
    static final long SERVE_BYTES = 8_388_608L;
    static final int WHOLE_FILE_MAX = 36_701;
    static final int PREVIEW_MAX = 36_701;
    static final int PREVIEW_SIDE_MAX = 320;
    static final int VOICE_MAX = 1_048_576;
    static final int CHUNK_PAYLOAD = 36_952;
    static final long CLOCK_SLACK_SECONDS = 300L;
    static final long ANSWER_WAIT_MS = 8_000L;
    static final long STALL_MS = 30_000L;
    static final int SERVES_PER_ATTEMPT = 3;
    static final int PROBES_PER_ATTEMPT = 8;
    static final long ATTEMPT_MS = 24L * 3_600_000L;
    static final int SERVES_PER_HOUR = 4;
    static final int SERVES_PER_DAY = 24;
    static final int BATTERY_MIN_PERCENT = 30;
    static final String VOICE_SUFFIX = ".file.m4a";
    static final String[] PHOTO_EXTENSIONS = {"jpg", "jpeg", "png", "gif", "heic", "heif", "webp"};

    static final int NAME_BYTES = 25;
    static final int FILENAME_BYTES = 255;

    static final int VERDICT_SERVING = 0;
    static final int VERDICT_HIDDEN = 1;
    static final int VERDICT_UNKNOWN = 2;
    static final int VERDICT_BUSY = 3;
    static final int VERDICT_NOTHING = 4;

    static final int STATUS_COMPLETE = 0;
    static final int STATUS_STOPPED = 1;
    /** Not on the wire: a serve that ended with no 02 65 (rule 18). */
    static final int STATUS_CUT = 2;

    static final int SETTING_UNKNOWN = -1;
    static final int SETTING_HIDDEN = 0;
    static final int SETTING_VISIBLE = 1;

    static final int ACCEPT_TODAY = 0;
    static final int ACCEPT_SESSION = 1;
    static final int ACCEPT_DROP = 2;

    private NewMemberHistory()
    {
    }

    // ---- packets (section 4) ----

    /** {@code 02 60}: what a new member asks for. */
    static final class Request
    {
        final int session;
        final long since;
        final long until;
        /** 1 to 500: a larger number is taken as 500. */
        final int most;
        final int flags;

        Request(final int session, final long since, final long until, final int most, final int flags)
        {
            this.session = session;
            this.since = since;
            this.until = until;
            this.most = most;
            this.flags = flags;
        }
    }

    /** {@code 02 61}: the verdict of a member asked. */
    static final class Answer
    {
        final int session;
        final int verdict;
        final long coverFrom;
        final int rows;
        final long bytes;

        Answer(final int session, final int verdict, final long coverFrom, final int rows, final long bytes)
        {
            this.session = session;
            this.verdict = verdict;
            this.coverFrom = coverFrom;
            this.rows = rows;
            this.bytes = bytes;
        }
    }

    /** What {@code 02 62} and {@code 02 63} share: whose file it was, when, and its name. */
    static class FileRow
    {
        final int session;
        final byte[] msgId;
        final String author;
        final long ts;
        final String name;
        final String filename;

        FileRow(final int session, final byte[] msgId, final String author, final long ts, final String name,
                final String filename)
        {
            this.session = session;
            this.msgId = msgId;
            this.author = author;
            this.ts = ts;
            this.name = name;
            this.filename = filename;
        }
    }

    /** {@code 02 62}: the preview of a picture; {@code size} is the picture's. */
    static final class Preview extends FileRow
    {
        final long size;
        final int width;
        final int height;
        final byte[] jpeg;

        Preview(final int session, final byte[] msgId, final String author, final long ts, final String name,
                final String filename, final long size, final int width, final int height, final byte[] jpeg)
        {
            super(session, msgId, author, ts, name, filename);
            this.size = size;
            this.width = width;
            this.height = height;
            this.jpeg = jpeg;
        }
    }

    /** {@code 02 63}: a voice note whose parts follow. */
    static final class Voice extends FileRow
    {
        final int size;
        final int chunks;
        final byte[] sha256;

        Voice(final int session, final byte[] msgId, final String author, final long ts, final String name,
              final String filename, final int size, final int chunks, final byte[] sha256)
        {
            super(session, msgId, author, ts, name, filename);
            this.size = size;
            this.chunks = chunks;
            this.sha256 = sha256;
        }
    }

    /** {@code 02 64}: a part of a voice note. */
    static final class Part
    {
        final int session;
        final byte[] msgId;
        final int index;
        final byte[] payload;

        Part(final int session, final byte[] msgId, final int index, final byte[] payload)
        {
            this.session = session;
            this.msgId = msgId;
            this.index = index;
            this.payload = payload;
        }
    }

    /** {@code 02 65}: the end of a serve. */
    static final class End
    {
        final int session;
        final int status;
        final int rows;
        final long newest;

        End(final int session, final int status, final int rows, final long newest)
        {
            this.session = session;
            this.status = status;
            this.rows = rows;
            this.newest = newest;
        }
    }

    private static ByteBuffer head(final int size, final byte packetId)
    {
        final ByteBuffer buffer = ByteBuffer.allocate(size).order(ByteOrder.BIG_ENDIAN);
        buffer.put(MAGIC);
        buffer.put(VERSION);
        buffer.put(packetId);
        return buffer;
    }

    static byte[] request(final int session, final long since, final long until, final int most, final int flags)
    {
        return head(REQUEST_SIZE, PKT_REQUEST).putInt(session).putLong(since).putLong(until).putShort((short) most)
                .putShort((short) flags).array();
    }

    static byte[] answer(final int session, final int verdict, final long coverFrom, final int rows,
                         final long bytes)
    {
        return head(ANSWER_SIZE, PKT_ANSWER).putInt(session).put((byte) verdict).putLong(coverFrom)
                .putShort((short) rows).putInt((int) bytes).array();
    }

    static byte[] preview(final Preview p)
    {
        final ByteBuffer buffer = head(PREVIEW_HEADER + p.jpeg.length, PKT_PREVIEW);
        fileHead(buffer, p);
        return buffer.putLong(p.size).putShort((short) p.width).putShort((short) p.height).put(p.jpeg).array();
    }

    static byte[] voice(final Voice v)
    {
        final ByteBuffer buffer = head(VOICE_SIZE, PKT_VOICE);
        fileHead(buffer, v);
        return buffer.putInt(v.size).putShort((short) v.chunks).put(v.sha256).array();
    }

    static byte[] part(final int session, final byte[] msgId, final int index, final byte[] payload,
                       final int offset, final int length)
    {
        return head(PART_HEADER + length, PKT_PART).putInt(session).put(msgId, 0, 32).putShort((short) index)
                .put(payload, offset, length).array();
    }

    static byte[] end(final int session, final int status, final int rows, final long newest)
    {
        return head(END_SIZE, PKT_END).putInt(session).put((byte) status).putShort((short) rows).putLong(newest)
                .array();
    }

    static byte[] setting(final boolean visible)
    {
        return head(SETTING_SIZE, PKT_SETTING).put((byte) (visible ? 1 : 0)).array();
    }

    private static void fileHead(final ByteBuffer buffer, final FileRow row)
    {
        buffer.putInt(row.session);
        buffer.put(row.msgId, 0, 32);
        buffer.put(hex(row.author), 0, 32);
        buffer.putLong(row.ts);
        buffer.put(fixed(row.name, NAME_BYTES));
        buffer.put(fixed(row.filename, FILENAME_BYTES));
    }

    /**
     * UTF-8 cut at {@code size} bytes before a character, never inside one (docs/NAMES.md §9, as the desktop and iOS
     * cut it), zero padded, as {@code 01 02} and {@code 01 03} carry names.
     */
    static byte[] fixed(final String text, final int size)
    {
        final byte[] out = new byte[size];
        final byte[] raw = HelperGeneric.truncate_utf8_to_max_bytes(text, size).getBytes(StandardCharsets.UTF_8);
        System.arraycopy(raw, 0, out, 0, Math.min(size, raw.length));
        return out;
    }

    private static String unfixed(final byte[] data, final int from, final int size)
    {
        int end = from;
        while (end < from + size && data[end] != 0)
        {
            end++;
        }
        return new String(data, from, end - from, StandardCharsets.UTF_8);
    }

    /** Whether {@code data} starts with the magic, version 2 and that packet id. */
    static boolean is(final byte[] data, final long length, final byte packetId)
    {
        if (data == null || length < 8 || data.length < length)
        {
            return false;
        }
        for (int i = 0; i < MAGIC.length; i++)
        {
            if (data[i] != MAGIC[i])
            {
                return false;
            }
        }
        return data[6] == VERSION && data[7] == packetId;
    }

    /** Whether the packet is one of this contract ({@code 02 60} to {@code 02 66}). */
    static boolean isOurs(final byte[] data, final long length)
    {
        return data != null && length >= 8 && data.length >= length && is(data, length, data[7])
               && data[7] >= PKT_REQUEST && data[7] <= PKT_SETTING;
    }

    private static ByteBuffer body(final byte[] data, final int length)
    {
        return ByteBuffer.wrap(data, 8, length - 8).order(ByteOrder.BIG_ENDIAN);
    }

    static Request readRequest(final byte[] data, final long length)
    {
        if (!is(data, length, PKT_REQUEST) || length != REQUEST_SIZE)
        {
            return null;
        }
        final ByteBuffer b = body(data, (int) length);
        final int session = b.getInt();
        final long since = b.getLong();
        final long until = b.getLong();
        final int most = b.getShort() & 0xffff;
        final int flags = b.getShort() & 0xffff;
        if (session == 0 || most == 0)
        {
            return null;
        }
        return new Request(session, since, until, Math.min(most, MOST_ROWS), flags);
    }

    static Answer readAnswer(final byte[] data, final long length)
    {
        if (!is(data, length, PKT_ANSWER) || length != ANSWER_SIZE)
        {
            return null;
        }
        final ByteBuffer b = body(data, (int) length);
        final int session = b.getInt();
        final int verdict = b.get() & 0xff;
        final long coverFrom = b.getLong();
        final int rows = b.getShort() & 0xffff;
        final long bytes = b.getInt() & 0xffffffffL;
        if (verdict > VERDICT_NOTHING)
        {
            return null;
        }
        return new Answer(session, verdict, coverFrom, rows, bytes);
    }

    static Preview readPreview(final byte[] data, final long length)
    {
        if (!is(data, length, PKT_PREVIEW) || length < PREVIEW_HEADER + 1 || length > PREVIEW_HEADER + PREVIEW_MAX)
        {
            return null;
        }
        final ByteBuffer b = body(data, (int) length);
        final int session = b.getInt();
        final byte[] msgId = new byte[32];
        b.get(msgId);
        final String author = upperHex(data, 44, 32);
        final long ts = ByteBuffer.wrap(data, 76, 8).order(ByteOrder.BIG_ENDIAN).getLong();
        final String name = unfixed(data, 84, NAME_BYTES);
        final String filename = unfixed(data, 109, FILENAME_BYTES);
        final ByteBuffer tail = ByteBuffer.wrap(data, 364, 12).order(ByteOrder.BIG_ENDIAN);
        final long size = tail.getLong();
        final int width = tail.getShort() & 0xffff;
        final int height = tail.getShort() & 0xffff;
        final int jpegLength = (int) length - PREVIEW_HEADER;
        final byte[] jpeg = new byte[jpegLength];
        System.arraycopy(data, PREVIEW_HEADER, jpeg, 0, jpegLength);
        if (jpegLength < 3 || jpeg[0] != (byte) 0xff || jpeg[1] != (byte) 0xd8 || jpeg[2] != (byte) 0xff
            || width < 1 || width > PREVIEW_SIDE_MAX || height < 1 || height > PREVIEW_SIDE_MAX
            || !isPhoto(filename))
        {
            return null;
        }
        return new Preview(session, msgId, author, ts, name, filename, size, width, height, jpeg);
    }

    static Voice readVoice(final byte[] data, final long length)
    {
        if (!is(data, length, PKT_VOICE) || length != VOICE_SIZE)
        {
            return null;
        }
        final ByteBuffer b = body(data, (int) length);
        final int session = b.getInt();
        final byte[] msgId = new byte[32];
        b.get(msgId);
        final String author = upperHex(data, 44, 32);
        final long ts = ByteBuffer.wrap(data, 76, 8).order(ByteOrder.BIG_ENDIAN).getLong();
        final String name = unfixed(data, 84, NAME_BYTES);
        final String filename = unfixed(data, 109, FILENAME_BYTES);
        final ByteBuffer tail = ByteBuffer.wrap(data, 364, 38).order(ByteOrder.BIG_ENDIAN);
        final long size = tail.getInt() & 0xffffffffL;
        final int chunks = tail.getShort() & 0xffff;
        final byte[] sha256 = new byte[32];
        tail.get(sha256);
        if (size < 1 || size > VOICE_MAX || chunks != chunksOf(size) || !isVoiceNote(filename))
        {
            return null;
        }
        return new Voice(session, msgId, author, ts, name, filename, (int) size, chunks, sha256);
    }

    static Part readPart(final byte[] data, final long length)
    {
        if (!is(data, length, PKT_PART) || length < PART_HEADER + 1 || length > PART_HEADER + CHUNK_PAYLOAD)
        {
            return null;
        }
        final ByteBuffer b = body(data, (int) length);
        final int session = b.getInt();
        final byte[] msgId = new byte[32];
        b.get(msgId);
        final int index = b.getShort() & 0xffff;
        final byte[] payload = new byte[(int) length - PART_HEADER];
        b.get(payload);
        return new Part(session, msgId, index, payload);
    }

    static End readEnd(final byte[] data, final long length)
    {
        if (!is(data, length, PKT_END) || length != END_SIZE)
        {
            return null;
        }
        final ByteBuffer b = body(data, (int) length);
        final int session = b.getInt();
        final int status = b.get() & 0xff;
        final int rows = b.getShort() & 0xffff;
        final long newest = b.getLong();
        if (status > STATUS_STOPPED)
        {
            return null;
        }
        return new End(session, status, rows, newest);
    }

    /** The value of a {@code 02 66}, or {@link #SETTING_UNKNOWN} when it is dropped. */
    static int readSetting(final byte[] data, final long length)
    {
        if (!is(data, length, PKT_SETTING) || length != SETTING_SIZE || (data[8] & 0xff) > 1)
        {
            return SETTING_UNKNOWN;
        }
        return data[8];
    }

    static int chunksOf(final long size)
    {
        return (int) ((size + CHUNK_PAYLOAD - 1) / CHUNK_PAYLOAD);
    }

    static boolean isPhoto(final String filename)
    {
        if (filename == null)
        {
            return false;
        }
        final int dot = filename.lastIndexOf('.');
        if (dot <= 0)
        {
            return false;
        }
        final String extension = filename.substring(dot + 1).toLowerCase(Locale.ROOT);
        for (final String photo : PHOTO_EXTENSIONS)
        {
            if (photo.equals(extension))
            {
                return true;
            }
        }
        return false;
    }

    /** KHANDAQ (14.12.2026): a voice note by the one rule of its name (AutoDownloadPreference.isVoiceNoteName). */
    static boolean isVoiceNote(final String filename)
    {
        return AutoDownloadPreference.isVoiceNoteName(filename);
    }

    // ---- the setting (section 1) ----

    /** Whether the group is Khandaq Community, whose setting is Visible whatever any packet says (rule 4). */
    static boolean isCommunity(final String chatId)
    {
        return chatId != null && KhandaqCommunity.CHAT_ID.equalsIgnoreCase(chatId);
    }

    /** What a member holds after a {@code 02 66} from a peer that is, or is not, the founder (rules 4 and 6). */
    static int settingAfter(final String chatId, final boolean fromFounder, final byte[] data, final long length,
                            final int held)
    {
        if (isCommunity(chatId))
        {
            return SETTING_VISIBLE;
        }
        if (!fromFounder)
        {
            return held;
        }
        final int value = readSetting(data, length);
        return value == SETTING_UNKNOWN ? held : value;
    }

    // ---- the candidates (rule 15) ----

    /** A peer of the group as the new member sees it. */
    static final class Peer
    {
        final String key;
        final boolean observer;
        final boolean online;
        final boolean own;

        Peer(final String key, final boolean observer, final boolean online, final boolean own)
        {
            this.key = key;
            this.observer = observer;
            this.online = online;
            this.own = own;
        }
    }

    /** The keys to ask, in order: online, not ours, not observers, not asked yet; the lowest key first. */
    static List<String> candidates(final Collection<Peer> peers, final Collection<String> asked)
    {
        final Set<String> done = new HashSet<>();
        for (final String key : asked)
        {
            done.add(key.toUpperCase(Locale.ROOT));
        }
        final List<String> keys = new ArrayList<>();
        for (final Peer peer : peers)
        {
            final String key = peer.key == null ? "" : peer.key.toUpperCase(Locale.ROOT);
            if (peer.online && !peer.own && !peer.observer && key.length() == 64 && !done.contains(key)
                && !keys.contains(key))
            {
                keys.add(key);
            }
        }
        // Upper-case hex of one length sorts as its bytes do.
        Collections.sort(keys);
        return keys;
    }

    // ---- what a server sends (rules 9 to 12) ----

    static final int FORM_TEXT = 0;
    static final int FORM_WHOLE = 1;
    static final int FORM_VOICE = 2;
    static final int FORM_PREVIEW = 3;

    /** A row the server holds, as the rules need it. */
    static final class Row
    {
        final long ts;
        final boolean text;
        /** UTF-8 bytes of a text, or the size of a file. */
        final long bytes;
        final String filename;
        /** The bytes of the preview the server can make of a picture, or -1 when it cannot. */
        final long preview;
        final boolean firstHand;
        final boolean privateRow;
        final boolean deleted;
        final boolean pending;
        final boolean hasAuthor;
        /** Whatever the caller needs back: the row of the database. */
        final Object tag;

        Row(final long ts, final boolean text, final long bytes, final String filename, final long preview,
            final boolean firstHand, final boolean privateRow, final boolean deleted, final boolean pending,
            final boolean hasAuthor, final Object tag)
        {
            this.ts = ts;
            this.text = text;
            this.bytes = bytes;
            this.filename = filename;
            this.preview = preview;
            this.firstHand = firstHand;
            this.privateRow = privateRow;
            this.deleted = deleted;
            this.pending = pending;
            this.hasAuthor = hasAuthor;
            this.tag = tag;
        }
    }

    /** A row picked for a serve, and how it goes. */
    static final class Pick
    {
        final Row row;
        final int form;
        final long bytes;

        Pick(final Row row, final int form, final long bytes)
        {
            this.row = row;
            this.form = form;
            this.bytes = bytes;
        }
    }

    /** What a serve sends, oldest first, and its bytes. */
    static final class Selection
    {
        final List<Pick> send;
        final long bytes;

        Selection(final List<Pick> send, final long bytes)
        {
            this.send = send;
            this.bytes = bytes;
        }
    }

    /** How a row goes (rule 9), or -1 when it does not. */
    static int formOf(final Row row)
    {
        if (row.text)
        {
            return FORM_TEXT;
        }
        if (row.bytes <= WHOLE_FILE_MAX)
        {
            return FORM_WHOLE;
        }
        if (isVoiceNote(row.filename))
        {
            return row.bytes <= VOICE_MAX ? FORM_VOICE : -1;
        }
        if (isPhoto(row.filename) && row.preview >= 0 && row.preview <= PREVIEW_MAX)
        {
            return FORM_PREVIEW;
        }
        return -1;
    }

    /**
     * Whether a row may go in a serve at all, whatever its form (rules 9 to 12): first-hand, not private, not deleted,
     * not pending, with its author, and of the window from {@code since} to {@code until}. KHANDAQ (task 41,
     * DESIGN-ngc-signed-history-sync.md section 12 rule 4): the files of a session's records are those of its window.
     */
    static boolean mayGo(final Row row, final long since, final long until, final long nowSeconds)
    {
        final long low = Math.max(since, nowSeconds - WINDOW_SECONDS);
        final long high = until != 0 ? until : nowSeconds + CLOCK_SLACK_SECONDS;
        return row.firstHand && !row.privateRow && !row.deleted && !row.pending && row.hasAuthor && row.ts >= low
               && row.ts < high;
    }

    /**
     * The rows of a serve (rules 9 to 12): the newest {@code most} of the window, walked from the newest while they
     * fit in 8 MiB (a file that does not is left out, a text that does not ends the walk), oldest first. {@code rows}
     * come in the order the server stored them.
     */
    static Selection select(final List<Row> rows, final long since, final long until, final int most,
                            final long nowSeconds)
    {
        final int take = Math.min(most, MOST_ROWS);
        final List<Integer> eligible = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++)
        {
            final Row row = rows.get(i);
            if (!mayGo(row, since, until, nowSeconds) || formOf(row) < 0)
            {
                continue;
            }
            eligible.add(i);
        }
        // Newest first: by the time on the row, then by the order stored, the later first.
        Collections.sort(eligible, (a, b) -> {
            final int byTime = Long.compare(rows.get(b).ts, rows.get(a).ts);
            return byTime != 0 ? byTime : Integer.compare(b, a);
        });
        final List<Pick> kept = new ArrayList<>();
        long total = 0L;
        for (int n = 0; n < eligible.size() && n < take; n++)
        {
            final Row row = rows.get(eligible.get(n));
            final int form = formOf(row);
            final long size = form == FORM_PREVIEW ? row.preview : row.bytes;
            if (total + size > SERVE_BYTES)
            {
                if (form == FORM_TEXT)
                {
                    break;
                }
                continue;
            }
            total += size;
            kept.add(new Pick(row, form, size));
        }
        Collections.reverse(kept);
        return new Selection(kept, total);
    }

    // ---- the server's verdict (rules 17 and 22) ----

    /** What a member knows of itself when it is asked. */
    static final class ServerState
    {
        final int setting;
        final boolean servingNow;
        final int lastHour;
        final int lastDay;
        final boolean servedAskerToday;
        final boolean phone;
        final boolean charging;
        final int battery;
        final boolean saver;
        final int rowsInWindow;

        ServerState(final int setting, final boolean servingNow, final int lastHour, final int lastDay,
                    final boolean servedAskerToday, final boolean phone, final boolean charging, final int battery,
                    final boolean saver, final int rowsInWindow)
        {
            this.setting = setting;
            this.servingNow = servingNow;
            this.lastHour = lastHour;
            this.lastDay = lastDay;
            this.servedAskerToday = servedAskerToday;
            this.phone = phone;
            this.charging = charging;
            this.battery = battery;
            this.saver = saver;
            this.rowsInWindow = rowsInWindow;
        }
    }

    static int verdict(final ServerState s)
    {
        if (s.setting == SETTING_HIDDEN)
        {
            return VERDICT_HIDDEN;
        }
        if (s.setting != SETTING_VISIBLE)
        {
            return VERDICT_UNKNOWN;
        }
        final boolean phoneLow = s.phone && !s.charging && (s.battery < BATTERY_MIN_PERCENT || s.saver);
        if (s.servingNow || s.lastHour >= SERVES_PER_HOUR || s.lastDay >= SERVES_PER_DAY || s.servedAskerToday
            || phoneLow)
        {
            return VERDICT_BUSY;
        }
        return s.rowsInWindow == 0 ? VERDICT_NOTHING : VERDICT_SERVING;
    }

    // ---- the new member's side (rules 19 and 27) ----

    /** Whether a history row is taken under the window of an open session, dropped, or left to today's rules. */
    static int accept(final boolean sessionOpen, final boolean fromServer, final long since, final long nowSeconds,
                      final long ts)
    {
        if (!sessionOpen || !fromServer)
        {
            return ACCEPT_TODAY;
        }
        return ts >= since - CLOCK_SLACK_SECONDS && ts <= nowSeconds + CLOCK_SLACK_SECONDS
               ? ACCEPT_SESSION
               : ACCEPT_DROP;
    }

    /**
     * What the new member asks the next candidate after a serve (rule 19), or null when the attempt is done.
     * {@code status} is {@link #STATUS_COMPLETE}, {@link #STATUS_STOPPED} or {@link #STATUS_CUT}.
     */
    static Request next(final Request request, final int status, final int got, final long newest,
                        final int answerRows, final long coverFrom, final int servesDone, final int probesDone)
    {
        if (servesDone >= SERVES_PER_ATTEMPT || probesDone >= PROBES_PER_ATTEMPT)
        {
            return null;
        }
        final int left = request.most - got;
        if (status != STATUS_COMPLETE)
        {
            if (got == 0)
            {
                return request;
            }
            return left <= 0 ? null : new Request(request.session, newest, request.until, left, request.flags);
        }
        if (answerRows >= request.most || coverFrom <= request.since || left <= 0)
        {
            return null;
        }
        return new Request(request.session, request.since, coverFrom, left, request.flags);
    }

    // ---- hex ----

    static String upperHex(final byte[] data, final int from, final int length)
    {
        final StringBuilder out = new StringBuilder(length * 2);
        for (int i = from; i < from + length; i++)
        {
            out.append(String.format(Locale.ROOT, "%02X", data[i] & 0xff));
        }
        return out.toString();
    }

    static byte[] hex(final String text)
    {
        final byte[] out = new byte[32];
        if (text == null)
        {
            return out;
        }
        final int n = Math.min(32, text.length() / 2);
        for (int i = 0; i < n; i++)
        {
            out[i] = (byte) Integer.parseInt(text.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }
}
