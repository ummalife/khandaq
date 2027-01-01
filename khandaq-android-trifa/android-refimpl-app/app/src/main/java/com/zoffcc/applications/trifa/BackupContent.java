package com.zoffcc.applications.trifa;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 2.5 and 4): the content of a version 2 backup, the sections one after
 * another, read as untrusted input with every rule of the contract (the port of profile_backup.read_content) and
 * written as the reference lays it out. Read as a stream: a chat line by line, a file in pieces as it is hashed, so
 * that a section larger than the memory is never held whole. What a restore does with what it reads is a {@link Sink}.
 */
final class BackupContent
{
    static final int META = 1;
    static final int IDENTITY = 2;
    static final int PROFILE = 3;
    static final int AVATAR = 4;
    static final int APPEARANCE = 5;
    static final int CHAT_LOOKS = 6;
    static final int CHAT_PICTURE = 7;
    static final int CHAT = 8;
    static final int FILE = 9;
    static final int NEEDED = 0x01;
    static final int SECTION_HEAD = 10;
    static final String FORMAT = "khandaq-backup";
    static final int LINE_MAX = 256 * 1024;
    static final int JSON_DEPTH_MAX = 16;
    static final long SAFE_INTEGER = (1L << 53) - 1;
    static final int NAME_MAX = 255;
    static final int TEXT_MAX = 64 * 1024;
    static final int BLOCKED_MAX = 10_000;
    static final int AVATAR_MAX = 1024 * 1024;
    static final int CHAT_LOOKS_MAX = 10_000;
    static final int HIDDEN_MAX = 10_000;
    /** At most this many drafts of topics on a group's chat line: as many as a group holds topics (rule 19). */
    static final int TOPIC_DRAFTS_MAX = 100;
    static final int SOUND_MAX = 64;
    static final int REACTIONS_MAX = 64;
    static final int ACTORS_MAX = 1_000;
    static final int EMOJI_MAX = 32;
    static final List<String> CLIENTS = Collections.unmodifiableList(Arrays.asList("android", "ios", "desktop"));
    static final List<String> STATES = Collections.unmodifiableList(Arrays.asList("unsent", "sent", "delivered",
                                                                                   "read"));
    private static final byte[] SAVE_HEAD = {0, 0, 0, 0, 0x1f, 0x1b, (byte) 0xed, 0x15};

    private BackupContent()
    {
    }

    /** The largest body read of a kind before its body is read; a chat and a file have no cap of their own. */
    static long sectionMax(final int kind)
    {
        switch (kind)
        {
            case META:
                return 64 * 1024;
            case IDENTITY:
                return 64L * 1024 * 1024;
            case PROFILE:
            case CHAT_LOOKS:
                return 4L * 1024 * 1024;
            case AVATAR:
                return AVATAR_MAX;
            case APPEARANCE:
                return 2162688;
            case CHAT_PICTURE:
                return 64 + 2L * 1024 * 1024;
            default:
                return Long.MAX_VALUE;
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Reading
    // ---------------------------------------------------------------------------------------------

    /** What a restore does with the sections it reads, in their order. Every argument has passed its checks. */
    interface Sink
    {
        void meta(Map<String, Object> meta) throws IOException;

        void identity(byte[] save) throws IOException;

        void profile(List<String> blocked) throws IOException;

        /** KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): the default auto-delete timer of the profile, 0 for none. */
        default void autoDeleteDefault(final long seconds) throws IOException
        {
        }

        /** KHANDAQ (task 32, docs/COMMUNITY-HINT.md rule 9): Got it was pressed on the card of Khandaq Community. */
        default void communityHintSeen() throws IOException
        {
        }

        /**
         * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.9): who sees that the person is online; Everyone without it.
         */
        default void onlineSeenBy(final OnlineSeenBy setting) throws IOException
        {
        }

        /** The person's own picture, "png" or "jpeg", as its bytes came: decode it before anything keeps it. */
        void avatar(byte[] picture, String kind) throws IOException;

        /** A look read as Import appearance reads a file; a refused one is told with its code and not restored. */
        void appearance(KqExchange.Read read, byte[] file) throws IOException;

        /** The per-chat map: each entry as it came, read by the caller as a stored entry is (KqBackground.read). */
        void chatLooks(Map<String, Object> entries) throws IOException;

        void chatPicture(String key, byte[] jpeg) throws IOException;

        void chat(Map<String, Object> header) throws IOException;

        void message(Map<String, Object> message) throws IOException;

        /** The end of a chat: how many lines of a kind of a newer version were left out. */
        void chatEnd(int skipped) throws IOException;

        /** Where the bytes of a file go while they are hashed; null to only check them. */
        OutputStream file(String sha256) throws IOException;

        /** A file's bytes all came and hash to its name; {@link #file}'s stream was closed before. */
        void fileEnd(String sha256, long size) throws IOException;
    }

    /** A sink that only lets every rule be checked: nothing is kept (the staging pass, the refusals). */
    static final Sink CHECK_ONLY = new Sink()
    {
        @Override
        public void meta(final Map<String, Object> meta)
        {
        }

        @Override
        public void identity(final byte[] save)
        {
            Arrays.fill(save, (byte) 0);
        }

        @Override
        public void profile(final List<String> blocked)
        {
        }

        @Override
        public void avatar(final byte[] picture, final String kind)
        {
        }

        @Override
        public void appearance(final KqExchange.Read read, final byte[] file)
        {
        }

        @Override
        public void chatLooks(final Map<String, Object> entries)
        {
        }

        @Override
        public void chatPicture(final String key, final byte[] jpeg)
        {
        }

        @Override
        public void chat(final Map<String, Object> header)
        {
        }

        @Override
        public void message(final Map<String, Object> message)
        {
        }

        @Override
        public void chatEnd(final int skipped)
        {
        }

        @Override
        public OutputStream file(final String sha256)
        {
            return null;
        }

        @Override
        public void fileEnd(final String sha256, final long size)
        {
        }
    };

    /** What the content held, after its end was read and its counts held. */
    static final class Summary
    {
        Map<String, Object> meta;
        int chats;
        long messages;
        int files;
        long fileBytes;
        int skippedLines;
        int unknownSections;
        boolean lookRefused;
    }

    /** Only the meta section of a content, the first: what a restore shows before it reads the rest (section 8). */
    static Map<String, Object> readMeta(final InputStream content) throws BackupV2.Refused, IOException
    {
        final Head head = head(content);
        if (head == null || head.kind != META)
        {
            throw damaged("meta and identity first");
        }
        return checkMeta(body(content, head));
    }

    /** Every section of a content, every rule of section 4, the counts at the end; the sink takes what it reads. */
    static Summary read(final InputStream content, final Sink sink) throws BackupV2.Refused, IOException
    {
        final Summary summary = new Summary();
        Head head = head(content);
        if (head == null || head.kind != META)
        {
            throw damaged("meta and identity first");
        }
        summary.meta = checkMeta(body(content, head));
        sink.meta(summary.meta);
        head = head(content);
        if (head == null || head.kind != IDENTITY)
        {
            throw damaged("meta and identity first");
        }
        final byte[] save = body(content, head);
        if (save.length < SAVE_HEAD.length || !Arrays.equals(Arrays.copyOf(save, SAVE_HEAD.length), SAVE_HEAD))
        {
            throw damaged("identity");
        }
        sink.identity(save);
        int last = IDENTITY;
        final Set<Integer> single = new HashSet<>();
        final Set<String> chats = new HashSet<>();
        final Set<String> files = new HashSet<>();
        while ((head = head(content)) != null)
        {
            final int kind = head.kind;
            if (kind < META || kind > FILE)
            {
                if ((head.flags & NEEDED) != 0)
                {
                    throw new BackupV2.Refused(BackupV2.Refused.NEWER, "section " + kind);
                }
                skip(content, head.length);
                summary.unknownSections++;
                continue;
            }
            if (kind < last || kind == META || kind == IDENTITY)
            {
                throw damaged("section order");
            }
            last = kind;
            if (kind <= CHAT_LOOKS && !single.add(kind))
            {
                throw damaged("two sections of a kind");
            }
            switch (kind)
            {
                case PROFILE:
                    final byte[] profile = body(content, head);
                    sink.profile(checkProfile(profile));
                    sink.autoDeleteDefault(checkAutoDeleteDefault(profile));
                    if (checkCommunityHintSeen(profile))
                    {
                        sink.communityHintSeen();
                    }
                    sink.onlineSeenBy(checkOnlineSeenBy(profile));
                    break;
                case AVATAR:
                {
                    final byte[] picture = body(content, head);
                    final String pictureKind = pictureKind(picture);
                    if (pictureKind == null)
                    {
                        throw damaged("avatar");
                    }
                    sink.avatar(picture, pictureKind);
                    break;
                }
                case APPEARANCE:
                {
                    final byte[] file = body(content, head);
                    final KqExchange.Read look = KqExchange.readFile(file);
                    summary.lookRefused = !look.ok;
                    sink.appearance(look, file);
                    break;
                }
                case CHAT_LOOKS:
                    sink.chatLooks(checkChatLooks(body(content, head)));
                    break;
                case CHAT_PICTURE:
                {
                    final byte[] body = body(content, head);
                    final String key = body.length >= 64 ? new String(body, 0, 64, StandardCharsets.ISO_8859_1) : "";
                    final byte[] jpeg = body.length >= 64 ? Arrays.copyOfRange(body, 64, body.length) : new byte[0];
                    if (!isKey(key) || !"jpeg".equals(pictureKind(jpeg)))
                    {
                        throw damaged("chat-picture");
                    }
                    sink.chatPicture(key, jpeg);
                    break;
                }
                case CHAT:
                    summary.messages += readChat(new Bounded(content, head.length), sink, chats, summary);
                    summary.chats++;
                    break;
                default:
                    summary.fileBytes += readFile(new Bounded(content, head.length), sink, files);
                    summary.files++;
                    break;
            }
        }
        final Map<?, ?> counts = (Map<?, ?>) summary.meta.get("counts");
        if (whole(counts.get("chats")) != summary.chats || whole(counts.get("messages")) != summary.messages
            || whole(counts.get("files")) != summary.files || whole(counts.get("fileBytes")) != summary.fileBytes)
        {
            throw damaged("counts");
        }
        return summary;
    }

    private static final class Head
    {
        int kind;
        int flags;
        long length;
    }

    /** The next section's head, null at the end of the content; a head cut short is damaged. */
    private static Head head(final InputStream content) throws IOException
    {
        final byte[] bytes = new byte[SECTION_HEAD];
        final int got = BackupV2.readUpTo(content, bytes);
        if (got == 0)
        {
            return null;
        }
        if (got < SECTION_HEAD)
        {
            throw damaged("section head");
        }
        final Head head = new Head();
        head.kind = bytes[0] & 0xff;
        head.flags = bytes[1] & 0xff;
        long length = 0;
        for (int i = 2; i < SECTION_HEAD; i++)
        {
            length = (length << 8) | (bytes[i] & 0xff);
        }
        if (length < 0 || (head.kind >= META && head.kind <= FILE && length > sectionMax(head.kind)))
        {
            throw damaged("section too large");
        }
        head.length = length;
        return head;
    }

    private static byte[] body(final InputStream content, final Head head) throws IOException
    {
        if (head.length > Integer.MAX_VALUE - 8)
        {
            throw damaged("section length");
        }
        final byte[] body = new byte[(int) head.length];
        if (BackupV2.readUpTo(content, body) < body.length)
        {
            throw damaged("section length");
        }
        return body;
    }

    private static void skip(final InputStream content, final long length) throws IOException
    {
        final byte[] buf = new byte[8192];
        long left = length;
        while (left > 0)
        {
            final int n = content.read(buf, 0, (int) Math.min(buf.length, left));
            if (n < 0)
            {
                throw damaged("section length");
            }
            left -= n;
        }
    }

    /** The body of one section, no further; running out before its length is damaged. */
    private static final class Bounded extends InputStream
    {
        private final InputStream in;
        private long left;

        Bounded(final InputStream in, final long length)
        {
            this.in = in;
            left = length;
        }

        @Override
        public int read() throws IOException
        {
            final byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(final byte[] b, final int off, final int len) throws IOException
        {
            if (left == 0)
            {
                return -1;
            }
            final int n = in.read(b, off, (int) Math.min(len, left));
            if (n < 0)
            {
                throw damaged("section length");
            }
            left -= n;
            return n;
        }
    }

    // ---- meta, profile, chat looks ----

    static Map<String, Object> checkMeta(final byte[] body) throws BackupV2.Refused
    {
        final Map<String, Object> obj = object(body, "meta");
        if (!FORMAT.equals(obj.get("format")))
        {
            throw damaged("meta format");
        }
        if (!integer(obj.get("made"), 0, SAFE_INTEGER) || !CLIENTS.contains(obj.get("client"))
            || !text(obj.get("app"), 64, false) || !text(obj.get("name"), NAME_MAX, true))
        {
            throw damaged("meta");
        }
        final Object counts = obj.get("counts");
        if (!(counts instanceof Map))
        {
            throw damaged("meta counts");
        }
        final Map<String, Object> kept = new LinkedHashMap<>();
        for (final String key : new String[]{"chats", "messages", "files", "fileBytes"})
        {
            final Object value = ((Map<?, ?>) counts).get(key);
            if (!integer(value, 0, SAFE_INTEGER))
            {
                throw damaged("meta counts");
            }
            kept.put(key, value);
        }
        final Map<String, Object> out = new LinkedHashMap<>();
        for (final String key : new String[]{"made", "client", "app", "name"})
        {
            out.put(key, obj.get(key));
        }
        out.put("counts", kept);
        return out;
    }

    static List<String> checkProfile(final byte[] body) throws BackupV2.Refused
    {
        final Map<String, Object> obj = object(body, "profile");
        final Object blocked = obj.containsKey("blocked") ? obj.get("blocked") : new ArrayList<>();
        if (!(blocked instanceof List) || ((List<?>) blocked).size() > BLOCKED_MAX || !keys((List<?>) blocked))
        {
            throw damaged("profile blocked");
        }
        final List<String> out = new ArrayList<>();
        for (final Object key : (List<?>) blocked)
        {
            out.add((String) key);
        }
        return out;
    }

    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): "autoDeleteDefault" of the profile section, in seconds; 0 when it is
     * not there or is no period this version takes (an older reader skips the key as well).
     */
    static long checkAutoDeleteDefault(final byte[] body) throws BackupV2.Refused
    {
        return AutoDeleteBook.ownFromBackup(object(body, "profile").get("autoDeleteDefault"));
    }

    /**
     * KHANDAQ (task 32, docs/COMMUNITY-HINT.md rule 9): "communityHintSeen" of the profile section: true only for the
     * JSON value true; any other value, or none, is false and the line is read without it.
     */
    static boolean checkCommunityHintSeen(final byte[] body) throws BackupV2.Refused
    {
        return Boolean.TRUE.equals(object(body, "profile").get("communityHintSeen"));
    }

    /**
     * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.9): "onlineSeenBy" of the profile section: one of the three
     * values, as text; any other value, or none, reads as Everyone.
     */
    static OnlineSeenBy checkOnlineSeenBy(final byte[] body) throws BackupV2.Refused
    {
        return OnlineSeenBy.of(object(body, "profile").get(OnlineSeenBy.BACKUP_KEY));
    }

    static Map<String, Object> checkChatLooks(final byte[] body) throws BackupV2.Refused
    {
        final Map<String, Object> obj = object(body, "chat-looks");
        final Object chats = obj.get("chats");
        if (!(chats instanceof Map) || ((Map<?, ?>) chats).size() > CHAT_LOOKS_MAX)
        {
            throw damaged("chat-looks");
        }
        final Map<String, Object> out = new LinkedHashMap<>();
        for (final Map.Entry<?, ?> entry : ((Map<?, ?>) chats).entrySet())
        {
            if (!isKey(entry.getKey()))
            {
                throw damaged("chat-looks");
            }
            out.put((String) entry.getKey(), entry.getValue());
        }
        return out;
    }

    /** "png" or "jpeg" by its first bytes, null for anything else. */
    static String pictureKind(final byte[] data)
    {
        if (data.length >= 8 && (data[0] & 0xff) == 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G'
            && data[4] == '\r' && data[5] == '\n' && data[6] == 0x1a && data[7] == '\n')
        {
            return "png";
        }
        if (data.length >= 3 && (data[0] & 0xff) == 0xff && (data[1] & 0xff) == 0xd8 && (data[2] & 0xff) == 0xff)
        {
            return "jpeg";
        }
        return null;
    }

    // ---- chats ----

    private static long readChat(final InputStream body, final Sink sink, final Set<String> seen,
                                 final Summary summary) throws IOException
    {
        final byte[] first = line(body);
        if (first == null)
        {
            throw damaged("chat end");
        }
        final Map<String, Object> header = checkChatHeader(first);
        final String chat = (String) header.get("chat");
        final String ident = header.containsKey("key") ? (String) header.get("key") : "saved";
        if (!seen.add(ident))
        {
            throw damaged("two sections of a chat");
        }
        sink.chat(header);
        long lines = 0;
        int skipped = 0;
        long last = 0;
        byte[] line;
        while ((line = line(body)) != null)
        {
            lines++;
            final Map<String, Object> message = checkMessage(line, chat);
            if (message == null)
            {
                skipped++;
                continue;
            }
            final long t = whole(message.get("t"));
            if (t < last)
            {
                throw damaged("message order");
            }
            last = t;
            sink.message(message);
        }
        summary.skippedLines += skipped;
        sink.chatEnd(skipped);
        return lines;
    }

    /**
     * The next line of a chat without its line feed; null at the end of the section. A line above 256 KiB, an empty
     * line, a carriage return before the feed or a section that does not end with a feed is damaged.
     */
    private static byte[] line(final InputStream body) throws IOException
    {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        int b;
        boolean any = false;
        while ((b = body.read()) >= 0)
        {
            any = true;
            if (b == '\n')
            {
                final byte[] line = out.toByteArray();
                if (line.length == 0 || line[line.length - 1] == '\r')
                {
                    throw damaged("chat line");
                }
                return line;
            }
            if (out.size() >= LINE_MAX)
            {
                throw damaged("chat line");
            }
            out.write(b);
        }
        if (any)
        {
            throw damaged("chat end");
        }
        return null;
    }

    static Map<String, Object> checkChatHeader(final byte[] line) throws BackupV2.Refused
    {
        final Map<String, Object> obj = object(line, "chat header");
        final Object chat = obj.get("chat");
        if (!"person".equals(chat) && !"group".equals(chat) && !"saved".equals(chat))
        {
            throw damaged("chat kind");
        }
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put("chat", chat);
        if ("saved".equals(chat))
        {
            if (obj.containsKey("key"))
            {
                throw damaged("saved key");
            }
        }
        else if (!isKey(obj.get("key")))
        {
            throw damaged("chat key");
        }
        else
        {
            out.put("key", obj.get("key"));
        }
        final boolean person = "person".equals(chat);
        final boolean group = "group".equals(chat);
        final boolean saved = "saved".equals(chat);
        for (final String name : new String[]{"alias", "note", "verified", "name", "selfName", "left", "hidden",
                                              "newMemberHistory", "signKey", "muted", "sound", "pinned", "favourite",
                                              "draft"})
        {
            if (!obj.containsKey(name))
            {
                continue;
            }
            final Object v = obj.get(name);
            final boolean ok;
            switch (name)
            {
                case "alias":
                    ok = person && text(v, NAME_MAX, false);
                    break;
                case "note":
                    ok = person && text(v, TEXT_MAX, false);
                    break;
                case "verified":
                    ok = person && integer(v, 0, SAFE_INTEGER);
                    break;
                case "name":
                    ok = group && text(v, NAME_MAX, true);
                    break;
                case "selfName":
                    ok = group && text(v, NAME_MAX, false);
                    break;
                case "left":
                    ok = group && v instanceof Boolean;
                    break;
                case "hidden":
                    ok = group && v instanceof List && ((List<?>) v).size() <= HIDDEN_MAX && keys((List<?>) v);
                    break;
                case "newMemberHistory":
                    ok = group && ("visible".equals(v) || "hidden".equals(v));
                    break;
                case "signKey":
                    ok = group && isKey(v);
                    break;
                case "muted":
                    ok = !saved && (isMinusOne(v) || integer(v, 1, SAFE_INTEGER));
                    break;
                case "sound":
                    ok = !saved && text(v, SOUND_MAX, false);
                    break;
                case "pinned":
                    ok = v instanceof Boolean;
                    break;
                case "favourite":
                    ok = !saved && v instanceof Boolean;
                    break;
                default:
                    ok = text(v, TEXT_MAX, false);
                    break;
            }
            if (!ok)
            {
                throw damaged("chat " + name);
            }
            out.put(name, v);
        }
        // KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): the timer of a chat with a person, our own timer in a group (0
        // for off reads, as in the reference); a value this version cannot read is left out, as an older reader
        // leaves the key.
        if (person && AutoDeleteBook.fromBackup(obj.get("autoDelete"), (String) obj.get("key")) != null)
        {
            out.put("autoDelete", obj.get("autoDelete"));
        }
        final Object own = obj.get("autoDeleteOwn");
        if (group && (AutoDeleteBook.ownFromBackup(own) > 0 || integer(own, 0, 0)))
        {
            out.put("autoDeleteOwn", obj.get("autoDeleteOwn"));
        }
        // KHANDAQ (GRP-16, docs/PROFILE-BACKUP.md 4.7): the drafts of a group's topics, kept whole when they read and
        // left out whole when they do not, as an older reader leaves the key: never a refusal.
        if (group && topicDrafts(obj.get("topicDrafts")))
        {
            out.put("topicDrafts", obj.get("topicDrafts"));
        }
        return out;
    }

    /**
     * KHANDAQ (GRP-16, docs/PROFILE-BACKUP.md 4.7): "topicDrafts" as a reader keeps it: 1 to 100 topics, each by its id
     * (isTopicId) to the words left in its field, a text of 1 byte to 64 KiB, those words at most 64 KiB together.
     */
    static boolean topicDrafts(final Object value)
    {
        if (!(value instanceof Map))
        {
            return false;
        }
        final Map<?, ?> drafts = (Map<?, ?>) value;
        if (drafts.isEmpty() || drafts.size() > TOPIC_DRAFTS_MAX)
        {
            return false;
        }
        long bytes = 0;
        for (final Map.Entry<?, ?> draft : drafts.entrySet())
        {
            if (!isTopicId(draft.getKey()) || !text(draft.getValue(), TEXT_MAX, false))
            {
                return false;
            }
            bytes += ((String) draft.getValue()).getBytes(StandardCharsets.UTF_8).length;
        }
        return bytes <= TEXT_MAX;
    }

    /** A topic's id as a backup writes it: 16 hexadecimal digits in upper case, not all 0. */
    static boolean isTopicId(final Object value)
    {
        return value instanceof String && ((String) value).length() == 16 && upperHex((String) value)
               && !"0000000000000000".equals(value);
    }

    /** A message line; null for a line of a kind a newer version writes (none of text, file, call). */
    static Map<String, Object> checkMessage(final byte[] line, final String chat) throws BackupV2.Refused
    {
        final Map<String, Object> obj = object(line, "message");
        final List<String> kinds = new ArrayList<>();
        for (final String kind : new String[]{"text", "file", "call"})
        {
            if (obj.containsKey(kind))
            {
                kinds.add(kind);
            }
        }
        if (kinds.isEmpty())
        {
            return null;
        }
        if (kinds.size() != 1)
        {
            throw damaged("message kinds");
        }
        final String kind = kinds.get(0);
        if (!integer(obj.get("t"), 0, SAFE_INTEGER))
        {
            throw damaged("message t");
        }
        final Object sender = obj.get("from");
        if (!("me".equals(sender) || (isKey(sender) && !"saved".equals(chat))))
        {
            throw damaged("message from");
        }
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put("t", obj.get("t"));
        out.put("from", sender);
        if ("text".equals(kind))
        {
            if (!text(obj.get("text"), TEXT_MAX, false))
            {
                throw damaged("message text");
            }
            out.put("text", obj.get("text"));
        }
        else if ("file".equals(kind))
        {
            final Object f = obj.get("file");
            if (!(f instanceof Map))
            {
                throw damaged("message file");
            }
            final Map<?, ?> file = (Map<?, ?>) f;
            if (!text(file.get("name"), NAME_MAX, false) || !integer(file.get("size"), 0, SAFE_INTEGER)
                || !isKey(file.get("id")) || (file.containsKey("sha256") && !isKey(file.get("sha256"))))
            {
                throw damaged("message file");
            }
            final Map<String, Object> kept = new LinkedHashMap<>();
            for (final String key : new String[]{"name", "size", "id", "sha256"})
            {
                if (file.containsKey(key))
                {
                    kept.put(key, file.get(key));
                }
            }
            out.put("file", kept);
        }
        else
        {
            final Object c = obj.get("call");
            if (!"person".equals(chat) || !(c instanceof Map) || !integer(((Map<?, ?>) c).get("seconds"), 0,
                                                                             SAFE_INTEGER)
                || !(((Map<?, ?>) c).get("answered") instanceof Boolean))
            {
                throw damaged("message call");
            }
            final Map<String, Object> kept = new LinkedHashMap<>();
            kept.put("seconds", ((Map<?, ?>) c).get("seconds"));
            kept.put("answered", ((Map<?, ?>) c).get("answered"));
            out.put("call", kept);
        }
        final boolean ours = "me".equals(sender);
        final boolean group = "group".equals(chat);
        final boolean person = "person".equals(chat);
        final boolean text = "text".equals(kind);
        final boolean call = "call".equals(kind);
        for (final String name : new String[]{"name", "state", "v3", "gid", "private", "synced", "unconfirmed",
                                              "edited", "reply", "caption", "action", "pinned", "reactions"})
        {
            if (!obj.containsKey(name))
            {
                continue;
            }
            final Object v = obj.get(name);
            final boolean ok;
            switch (name)
            {
                case "name":
                    ok = group && text(v, NAME_MAX, true);
                    break;
                case "state":
                    ok = ours && !"saved".equals(chat) && !call && STATES.contains(v);
                    break;
                case "v3":
                    ok = person && text && isKey(v);
                    break;
                case "gid":
                    ok = group && text && v instanceof String && ((String) v).length() == 8 && upperHex((String) v);
                    break;
                case "private":
                    ok = group && !call && isKey(v);
                    break;
                case "synced":
                case "unconfirmed":
                    ok = group && !ours && Boolean.TRUE.equals(v);
                    break;
                case "edited":
                    ok = text && integer(v, 0, SAFE_INTEGER);
                    break;
                case "reply":
                    ok = "file".equals(kind) && text(v, TEXT_MAX, false);
                    break;
                case "caption":
                case "action":
                    ok = text && Boolean.TRUE.equals(v);
                    break;
                case "pinned":
                    ok = !call && Boolean.TRUE.equals(v);
                    break;
                default:
                    ok = !call && reactions(v);
                    break;
            }
            if (!ok)
            {
                throw damaged("message " + name);
            }
            out.put(name, v);
        }
        // KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): the end of a message under an auto-delete timer, Unix ms.
        if (!"saved".equals(chat) && integer(obj.get("expires"), 1, SAFE_INTEGER))
        {
            out.put("expires", obj.get("expires"));
        }
        // KHANDAQ (GRP-24, docs/PROFILE-BACKUP.md 4.7): when a file of a member of a group said it was sent, kept when
        // it reads (1 to t), else left out.
        if (group && !ours && "file".equals(kind) && integer(obj.get("sentAt"), 1, ((Number) obj.get("t")).longValue()))
        {
            out.put("sentAt", obj.get("sentAt"));
        }
        // KHANDAQ (MSG-35, docs/PROFILE-BACKUP.md 4.7): when a text of a member of a group said it was written (its
        // author's 02 69), kept when it reads (1 to t), else left out.
        if (group && !ours && text && integer(obj.get("written"), 1, ((Number) obj.get("t")).longValue()))
        {
            out.put("written", obj.get("written"));
        }
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Not sent; docs/PROFILE-BACKUP.md 4.7): on a group's file
        // of ours, the way its caption took ("", or the SHA-256 of the bytes it went in, in the fields of its BEGIN);
        // on a group's file of another member, the tail its caption came in (section 11.4, The mark: the SHA-256 of
        // the bytes it came in, in the fields of a BEGIN or record); on a group's text with no gid that is not unsent,
        // ours or a member's, the id of the file it is a row of the caption of. Each kept when it reads, else left
        // out: never a refusal.
        final Object way = obj.get("captionWay");
        if (group && ours && "file".equals(kind) && ("".equals(way) || isKey(way)))
        {
            out.put("captionWay", way);
        }
        final Object tail = obj.get("captionTail");
        if (group && !ours && "file".equals(kind) && isKey(tail))
        {
            out.put("captionTail", tail);
        }
        final Object captionOf = obj.get("captionOf");
        if (group && text && isKey(captionOf) && !obj.containsKey("gid") && !"unsent".equals(obj.get("state")))
        {
            out.put("captionOf", captionOf);
        }
        return out;
    }

    private static boolean reactions(final Object value)
    {
        if (!(value instanceof List) || ((List<?>) value).size() > REACTIONS_MAX)
        {
            return false;
        }
        final Set<Object> emoji = new HashSet<>();
        for (final Object item : (List<?>) value)
        {
            if (!(item instanceof Map) || !text(((Map<?, ?>) item).get("e"), EMOJI_MAX, false)
                || !emoji.add(((Map<?, ?>) item).get("e")))
            {
                return false;
            }
            final Object by = ((Map<?, ?>) item).get("by");
            if (!(by instanceof List) || ((List<?>) by).isEmpty() || ((List<?>) by).size() > ACTORS_MAX
                || new HashSet<>((List<?>) by).size() != ((List<?>) by).size())
            {
                return false;
            }
            for (final Object actor : (List<?>) by)
            {
                if (!("me".equals(actor) || isKey(actor) || isHashed(actor)))
                {
                    return false;
                }
            }
        }
        return true;
    }

    // ---- files ----

    private static long readFile(final InputStream body, final Sink sink, final Set<String> seen) throws IOException
    {
        final byte[] digest = new byte[32];
        if (BackupV2.readUpTo(body, digest) < digest.length)
        {
            throw damaged("file");
        }
        final String name = hex(digest);
        if (!seen.add(name))
        {
            throw damaged("two sections of a file");
        }
        final MessageDigest sha = sha256();
        final OutputStream out = sink.file(name);
        long size = 0;
        final byte[] buf = new byte[65536];
        try
        {
            int n;
            while ((n = body.read(buf)) > 0)
            {
                sha.update(buf, 0, n);
                if (out != null)
                {
                    out.write(buf, 0, n);
                }
                size += n;
            }
        }
        finally
        {
            if (out != null)
            {
                out.close();
            }
        }
        if (!MessageDigest.isEqual(sha.digest(), digest))
        {
            throw damaged("file hash");
        }
        sink.fileEnd(name, size);
        return size;
    }

    // ---- JSON as every section reads it ----

    /** A JSON object read as untrusted input (2.5): KqExchange's reader, as json.loads reads, an object at the top. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> object(final byte[] data, final String what) throws BackupV2.Refused
    {
        if (KqExchange.depth(data) > JSON_DEPTH_MAX)
        {
            throw damaged(what + " depth");
        }
        final Object parsed;
        try
        {
            parsed = KqExchange.parseJson(data, JSON_DEPTH_MAX);
        }
        catch (KqExchange.Refused e)
        {
            throw damaged(what + " " + e.detail);
        }
        if (!(parsed instanceof Map))
        {
            throw damaged(what + " not an object");
        }
        return (Map<String, Object>) parsed;
    }

    static boolean integer(final Object value, final long low, final long high)
    {
        if (!(value instanceof Long) && !(value instanceof Integer))
        {
            return false;
        }
        final long v = ((Number) value).longValue();
        return v >= low && v <= high;
    }

    static boolean isMinusOne(final Object value)
    {
        return (value instanceof Long || value instanceof Integer) && ((Number) value).longValue() == -1;
    }

    static long whole(final Object value)
    {
        return value instanceof BigInteger ? -1 : ((Number) value).longValue();
    }

    /** A text: a string, not empty unless allowed, no lone surrogate, at most so many bytes of UTF-8. */
    static boolean text(final Object value, final int maxBytes, final boolean empty)
    {
        if (!(value instanceof String) || (((String) value).isEmpty() && !empty))
        {
            return false;
        }
        final String s = (String) value;
        int bytes = 0;
        for (int i = 0; i < s.length(); i++)
        {
            final char c = s.charAt(i);
            if (Character.isHighSurrogate(c))
            {
                if (i + 1 >= s.length() || !Character.isLowSurrogate(s.charAt(i + 1)))
                {
                    return false;
                }
                i++;
                bytes += 4;
            }
            else if (Character.isLowSurrogate(c))
            {
                return false;
            }
            else
            {
                bytes += c < 0x80 ? 1 : c < 0x800 ? 2 : 3;
            }
        }
        return bytes <= maxBytes;
    }

    /** A public key, a group's chat id or a hash of a file: 64 hexadecimal digits in upper case. */
    static boolean isKey(final Object value)
    {
        return value instanceof String && ((String) value).length() == 64 && upperHex((String) value);
    }

    /** A key by its hash: 32 hexadecimal digits in upper case. */
    static boolean isHashed(final Object value)
    {
        return value instanceof String && ((String) value).length() == 32 && upperHex((String) value);
    }

    private static boolean keys(final List<?> list)
    {
        final Set<Object> seen = new HashSet<>();
        for (final Object key : list)
        {
            if (!isKey(key) || !seen.add(key))
            {
                return false;
            }
        }
        return true;
    }

    private static boolean upperHex(final String s)
    {
        for (int i = 0; i < s.length(); i++)
        {
            final char c = s.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'A' && c <= 'F')))
            {
                return false;
            }
        }
        return true;
    }

    /** The hash of a key as the desktop and iOS keep reactions' actors: SHA-256 of the key in upper case, 16 bytes. */
    static String hashedKey(final String key)
    {
        return hex(Arrays.copyOf(sha256().digest(key.toUpperCase(Locale.ROOT).getBytes(StandardCharsets.US_ASCII)),
                                 16));
    }

    static String hex(final byte[] bytes)
    {
        final StringBuilder out = new StringBuilder(bytes.length * 2);
        for (final byte b : bytes)
        {
            out.append(Character.toUpperCase(Character.forDigit((b >> 4) & 0xf, 16)))
               .append(Character.toUpperCase(Character.forDigit(b & 0xf, 16)));
        }
        return out.toString();
    }

    static MessageDigest sha256()
    {
        try
        {
            return MessageDigest.getInstance("SHA-256");
        }
        catch (Exception e)
        {
            throw new IllegalStateException(e);
        }
    }

    static BackupV2.Refused damaged(final String detail)
    {
        return new BackupV2.Refused(BackupV2.Refused.DAMAGED, detail);
    }

    // ---------------------------------------------------------------------------------------------
    // Writing
    // ---------------------------------------------------------------------------------------------

    /** A section's head: its kind, its flags (needed or not) and the length of its body. */
    static void writeHead(final OutputStream out, final int kind, final boolean needed, final long length)
            throws IOException
    {
        final byte[] head = new byte[SECTION_HEAD];
        head[0] = (byte) kind;
        head[1] = (byte) (needed ? NEEDED : 0);
        for (int i = 0; i < 8; i++)
        {
            head[2 + i] = (byte) (length >>> (56 - 8 * i));
        }
        out.write(head);
    }

    static void writeSection(final OutputStream out, final int kind, final byte[] body) throws IOException
    {
        writeHead(out, kind, kind == META || kind == IDENTITY, body.length);
        out.write(body);
    }

    /** JSON as the reference writes it: keys in their order, no spaces, characters outside ASCII as they are. */
    static byte[] json(final Object value)
    {
        final StringBuilder out = new StringBuilder();
        json(out, value);
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void json(final StringBuilder out, final Object value)
    {
        if (value instanceof Map)
        {
            out.append('{');
            boolean first = true;
            for (final Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet())
            {
                if (!first)
                {
                    out.append(',');
                }
                first = false;
                quote(out, String.valueOf(entry.getKey()));
                out.append(':');
                json(out, entry.getValue());
            }
            out.append('}');
        }
        else if (value instanceof List)
        {
            out.append('[');
            boolean first = true;
            for (final Object item : (List<?>) value)
            {
                if (!first)
                {
                    out.append(',');
                }
                first = false;
                json(out, item);
            }
            out.append(']');
        }
        else if (value instanceof String)
        {
            quote(out, (String) value);
        }
        else if (value instanceof Boolean || value instanceof Long || value instanceof Integer)
        {
            out.append(value);
        }
        else if (value instanceof Double)
        {
            out.append(KqExchange.numberText((Double) value));
        }
        else if (value == null)
        {
            out.append("null");
        }
        else
        {
            throw new IllegalArgumentException("not a JSON value");
        }
    }

    private static void quote(final StringBuilder out, final String text)
    {
        out.append('"');
        for (int i = 0; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (c == '"' || c == '\\')
            {
                out.append('\\').append(c);
            }
            else if (c == '\n')
            {
                out.append("\\n");
            }
            else if (c == '\r')
            {
                out.append("\\r");
            }
            else if (c == '\t')
            {
                out.append("\\t");
            }
            else if (c < 0x20)
            {
                out.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
            }
            else
            {
                out.append(c);
            }
        }
        out.append('"');
    }
}
