package com.zoffcc.applications.trifa;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * KHANDAQ (0.2.64): the plaintext of a push preview (docs/PUSH_PREVIEWS.md, "Preview plaintext"): what an event
 * says about itself, built by the sender and read by the recipient. A compact UTF-8 JSON object of at most 900
 * bytes, fields in the order of the spec, so that one input always gives the same bytes. Pure Java: org.json is a
 * stub in the JVM unit tests, and the tests compare the bytes with the vectors of the spec.
 */
final class PushPreviewPayload
{
    static final String KIND_TEXT = "text";
    static final String KIND_VOICE = "voice";
    static final String KIND_VIDEO = "video";
    static final String KIND_PHOTO = "photo";
    static final String KIND_FILE = "file";
    static final String KIND_REACTION = "reaction";
    /**
     * KHANDAQ (task 18 R1; docs/PUSH_PREVIEWS.md, A call): a call to a phone that is asleep, or to a space that is
     * locked, which cannot ring. Read from R1, sent from R2: only n and ts, never a group event.
     */
    static final String KIND_CALL = "call";

    static final int VERSION = 1;
    static final int MAX_PLAINTEXT_BYTES = 900;
    /** b of a text, in user-perceived characters. */
    static final int TEXT_CHARACTERS = 140;
    /** b of a reaction: the reacted text. */
    static final int REACTED_TEXT_CHARACTERS = 80;
    /** n and g. */
    static final int NAME_CHARACTERS = 48;

    private static final String[] VIDEO_EXTENSIONS = {"mp4", "mov", "m4v", "webm", "mkv", "3gp", "avi"};
    private static final String[] PHOTO_EXTENSIONS = {"jpg", "jpeg", "png", "gif", "heic", "heif", "webp", "avif"};

    final String kind;
    String body;
    String reactedKind;
    String emoji;
    String senderName;
    String groupName;
    String groupId;
    /** gp: the sender's key in the group, given with a group text that has no event key (waitingGroupText). */
    String groupPeerKey;
    long ts;
    String eventKey;
    /**
     * KHANDAQ (parity GRP-08, docs/DESIGN-group-mentions-hidden.md section 4): m, 1 when the group text's mention block
     * lists the woken member, set per contact by the sender; null when absent (an older sender never sets it).
     */
    Integer mention;
    /**
     * KHANDAQ (owner task 4): the wake of a media album, carried by its item 0 (DESIGN-media-albums.md, 5.6): al its id
     * (16 lowercase hex), an how many items, av how many videos, ac its caption (first 140 characters, cut as b is).
     * Optional fields an old receiver ignores; albumId null for any other event.
     */
    String albumId;
    int albumCount;
    int albumVideos;
    String albumCaption;
    /**
     * KHANDAQ (15.12.2026, docs/PUSH_PREVIEWS.md, DESIGN-forward-multi.md 5.1): the wake of a forwarded file, which its
     * line does not wake: fn whom the line names ("" for nobody; first 48 characters), fc its words (first 140
     * characters, cut as b is; an album's words are its ac). Optional fields an old receiver ignores; forwardName null
     * for any other event.
     */
    String forwardName;
    String forwardCaption;
    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.10 rules 37 to 40): a group event in a topic: tid the topic id
     * (16 lowercase hex) where it stands on the sender's device, tt the title the sender holds (first 48 characters,
     * cut as n), with tid only. Optional fields an old receiver ignores; null in General and in a person's chat.
     */
    String forumTopicId;
    String forumTopicTitle;

    private PushPreviewPayload(final String kind)
    {
        this.kind = kind;
    }

    // ---- what the sender says ----

    /** A text: b is its first 140 characters, h is "t:" + its msgV3 hash when it has one. */
    static PushPreviewPayload text(final String text, final String msgV3Hash, final String senderName,
                                   final long tsSeconds)
    {
        final PushPreviewPayload p = new PushPreviewPayload(KIND_TEXT);
        p.body = nonEmpty(firstCharacters(text, TEXT_CHARACTERS));
        p.eventKey = textEventKey(msgV3Hash);
        p.senderName = nonEmpty(firstCharacters(senderName, NAME_CHARACTERS));
        p.ts = tsSeconds;
        return p;
    }

    /**
     * KHANDAQ (NOT-03, docs/WAKE.md W10; docs/PUSH_PREVIEWS.md, A call): a call says who calls and when, nothing
     * else: no b, no h (a call has no id a later Tox event could match), no group fields.
     */
    static PushPreviewPayload call(final String senderName, final long tsSeconds)
    {
        final PushPreviewPayload p = new PushPreviewPayload(KIND_CALL);
        p.senderName = nonEmpty(firstCharacters(senderName, NAME_CHARACTERS));
        p.ts = tsSeconds;
        return p;
    }

    /**
     * A file of the given kind (fileKind): b is its name for a plain file only, h is "f:" + its Tox file id when it
     * has one.
     */
    static PushPreviewPayload file(final String kind, final String fileName, final String fileIdHex,
                                   final String senderName, final long tsSeconds)
    {
        final PushPreviewPayload p = new PushPreviewPayload(isFileKind(kind) ? kind : KIND_FILE);
        p.body = KIND_FILE.equals(p.kind) ? nonEmpty(fileName) : null;
        p.eventKey = fileEventKey(fileIdHex);
        p.senderName = nonEmpty(firstCharacters(senderName, NAME_CHARACTERS));
        p.ts = tsSeconds;
        return p;
    }

    /**
     * A reaction: e, rk (the kind of the reacted message), b (the reacted text, first 80 characters, for a text only)
     * and h = "r:" + the anchor as on the wire + ":" + the emoji.
     */
    static PushPreviewPayload reaction(final String emoji, final String reactedKind, final String reactedText,
                                       final String anchorHex, final String senderName, final long tsSeconds)
    {
        final PushPreviewPayload p = new PushPreviewPayload(KIND_REACTION);
        p.emoji = nonEmpty(emoji);
        p.reactedKind = isMessageKind(reactedKind) ? reactedKind : null;
        p.body = KIND_TEXT.equals(p.reactedKind)
                 ? nonEmpty(firstCharacters(reactedText, REACTED_TEXT_CHARACTERS)) : null;
        p.eventKey = reactionEventKey(anchorHex, emoji);
        p.senderName = nonEmpty(firstCharacters(senderName, NAME_CHARACTERS));
        p.ts = tsSeconds;
        return p;
    }

    /**
     * KHANDAQ (0.2.69, group message wakes): a text to a group, b as for a text; h names it by toxcore's message id
     * and the sender's key in the group (groupTextEventKey), since a group text has no msgV3 hash. g and gid come
     * with inGroup.
     */
    static PushPreviewPayload groupText(final String text, final long messageId, final String senderPeerPubkey,
                                        final String senderName, final long tsSeconds)
    {
        final PushPreviewPayload p = text(text, null, senderName, tsSeconds);
        p.eventKey = groupTextEventKey(messageId, senderPeerPubkey);
        return p;
    }

    /**
     * KHANDAQ (0.2.69, group message wakes): a text to a group that has to wait on this device, since nobody else is
     * connected there. toxcore gives a text its message id only when it goes, so there is no h; gp, the sender's key
     * in the group, goes instead, and with b the recipient knows the text when it comes (PushPreviewSeen.forPreview).
     */
    static PushPreviewPayload waitingGroupText(final String text, final String senderPeerPubkey,
                                               final String senderName, final long tsSeconds)
    {
        final PushPreviewPayload p = text(text, null, senderName, tsSeconds);
        p.groupPeerKey = isHex64(senderPeerPubkey) ? senderPeerPubkey.toUpperCase(Locale.ROOT) : null;
        return p;
    }

    /** KHANDAQ (0.2.69, group message wakes): a file to a group, k and b as for a file, h its group file key. */
    static PushPreviewPayload groupFile(final String kind, final String fileName, final String fileHashHex,
                                        final String senderName, final long tsSeconds)
    {
        final PushPreviewPayload p = file(kind, fileName, null, senderName, tsSeconds);
        p.eventKey = groupFileEventKey(fileHashHex);
        return p;
    }

    /** KHANDAQ (owner task 4): k of an album: a photo, or a video when every item is one. */
    static String albumKind(final MediaAlbum.Tag tag)
    {
        return (tag.videos >= tag.count) ? KIND_VIDEO : KIND_PHOTO;
    }

    /** KHANDAQ (owner task 4): the same file as item 0 of an album: al, an, av and, with one, ac. */
    PushPreviewPayload inAlbum(final MediaAlbum.Tag tag, final String caption)
    {
        if (tag != null)
        {
            albumId = tag.albumId;
            albumCount = tag.count;
            albumVideos = tag.videos;
            albumCaption = nonEmpty(firstCharacters(caption, TEXT_CHARACTERS));
        }
        return this;
    }

    /**
     * KHANDAQ (15.12.2026, docs/PUSH_PREVIEWS.md): the same file forwarded with {@code line}: fn whom the line names
     * (the person its outer header names, without a group it may add; "" for nobody) and fc its words, which an album
     * keeps in ac instead. Nothing for a text that is no line of a forward.
     */
    PushPreviewPayload forwardedWith(final String line)
    {
        final AirForward forward = AirForward.ofLine(line);
        if ((forward == null) || forward.said.isEmpty())
        {
            return this;
        }
        forwardName = firstCharacters(forward.said.get(0).name, NAME_CHARACTERS);
        forwardCaption = (albumId != null) ? null
                                           : nonEmpty(firstCharacters(forward.words.trim(), TEXT_CHARACTERS));
        return this;
    }

    /**
     * KHANDAQ (GRP-16, rule 37): the same event in the topic {@code topicId}, with the title {@code title} held here;
     * nothing for General (null) or an id that is no topic's.
     */
    PushPreviewPayload inForumTopic(final String topicId, final String title)
    {
        if (ForumTopicRules.isTopicId(topicId))
        {
            forumTopicId = topicId;
            forumTopicTitle = nonEmpty(firstCharacters(title, NAME_CHARACTERS));
        }
        return this;
    }

    /** The same event in a group: g (its name as the sender sees it) and gid (its chat id). */
    PushPreviewPayload inGroup(final String name, final String chatIdHex)
    {
        groupName = nonEmpty(firstCharacters(name, NAME_CHARACTERS));
        groupId = (chatIdHex != null && PushPreviewCrypto.unhex(chatIdHex, PushPreviewCrypto.CHAT_ID_BYTES) != null)
                  ? chatIdHex.toUpperCase(Locale.ROOT) : null;
        return this;
    }

    boolean isGroupEvent()
    {
        return groupId != null || groupName != null;
    }

    // ---- event keys ----

    static String textEventKey(final String msgV3Hash)
    {
        return isHex64(msgV3Hash) ? "t:" + msgV3Hash.toUpperCase(Locale.ROOT) : null;
    }

    static String fileEventKey(final String fileIdHex)
    {
        return isHex64(fileIdHex) ? "f:" + fileIdHex.toUpperCase(Locale.ROOT) : null;
    }

    /**
     * KHANDAQ (0.2.69, group message wakes): "gt:" + toxcore's 32-bit message id (8 uppercase hex, big-endian) + ":" +
     * the sender's key in that group. The id alone repeats across members; with the key it names one message.
     */
    static String groupTextEventKey(final long messageId, final String senderPeerPubkey)
    {
        if (messageId < 0L || messageId > 0xFFFFFFFFL || !isHex64(senderPeerPubkey))
        {
            return null;
        }
        return String.format(Locale.ROOT, "gt:%08X:%s", messageId, senderPeerPubkey.toUpperCase(Locale.ROOT));
    }

    /** KHANDAQ (0.2.69, group message wakes): "gf:" + the file's 32-byte hash, the anchor a reaction to it takes. */
    static String groupFileEventKey(final String fileHashHex)
    {
        return isHex64(fileHashHex) ? "gf:" + fileHashHex.toUpperCase(Locale.ROOT) : null;
    }

    static String reactionEventKey(final String anchorHex, final String emoji)
    {
        if (anchorHex == null || anchorHex.isEmpty() || emoji == null || emoji.isEmpty())
        {
            return null;
        }
        for (int i = 0; i < anchorHex.length(); i++)
        {
            if (Character.digit(anchorHex.charAt(i), 16) < 0)
            {
                return null;
            }
        }
        return "r:" + anchorHex.toUpperCase(Locale.ROOT) + ":" + emoji;
    }

    // ---- kinds ----

    /**
     * The kind of a file from its name (sender side, docs/PUSH_PREVIEWS.md "Kinds from a file"): voice for the
     * voice note naming, video for a video extension or a video type the platform reports, photo for a photo
     * extension, otherwise file.
     */
    static String fileKind(final String fileName, final String mimeType)
    {
        final String trimmed = fileName == null ? "" : fileName.trim();
        // KHANDAQ (14.12.2026): a voice note by the one rule of its name (AutoDownloadPreference.isVoiceNoteName), on
        // the name as it came: lower case first would make a Kelvin sign a Latin k, which the rule never takes.
        if (AutoDownloadPreference.isVoiceNoteName(trimmed))
        {
            return KIND_VOICE;
        }
        final String name = trimmed.toLowerCase(Locale.ROOT);
        final int dot = name.lastIndexOf('.');
        final String extension = dot >= 0 ? name.substring(dot + 1) : "";
        if (contains(VIDEO_EXTENSIONS, extension)
            || (mimeType != null && mimeType.toLowerCase(Locale.ROOT).startsWith("video/")))
        {
            return KIND_VIDEO;
        }
        if (contains(PHOTO_EXTENSIONS, extension))
        {
            return KIND_PHOTO;
        }
        return KIND_FILE;
    }

    static boolean isFileKind(final String kind)
    {
        return KIND_VOICE.equals(kind) || KIND_VIDEO.equals(kind) || KIND_PHOTO.equals(kind) || KIND_FILE.equals(kind);
    }

    /** A kind a reacted message can have. */
    static boolean isMessageKind(final String kind)
    {
        return KIND_TEXT.equals(kind) || isFileKind(kind);
    }

    // ---- truncation ----

    /** The first maxCharacters user-perceived characters of text, nothing added; null stays null. */
    static String firstCharacters(final String text, final int maxCharacters)
    {
        if (text == null)
        {
            return null;
        }
        return text.substring(0, MessageSplitter.wholeCharactersEnd(text, maxCharacters));
    }

    // ---- JSON ----

    /**
     * The compact JSON, at most 900 bytes. KHANDAQ (15.12.2026, docs/PUSH_PREVIEWS.md "Over 900 bytes"): fc goes whole
     * first, then ac whole, then the text is shortened, then the group name, a whole character at a time, and a field
     * with nothing left goes; n, fn and k are never cut. Null when it still does not fit. KHANDAQ (GRP-16, rule 39):
     * before all of them tt goes whole; tid is never cut.
     */
    byte[] toJson()
    {
        byte[] json = serialize();
        if ((json.length > MAX_PLAINTEXT_BYTES) && (forumTopicTitle != null))
        {
            forumTopicTitle = null;
            json = serialize();
        }
        if ((json.length > MAX_PLAINTEXT_BYTES) && (forwardCaption != null))
        {
            forwardCaption = null;
            json = serialize();
        }
        if ((json.length > MAX_PLAINTEXT_BYTES) && (albumCaption != null))
        {
            albumCaption = null;
            json = serialize();
        }
        if (json.length <= MAX_PLAINTEXT_BYTES)
        {
            return json;
        }
        body = shortenToFit(Field.BODY);
        groupName = shortenToFit(Field.GROUP_NAME);
        json = serialize();
        return json.length <= MAX_PLAINTEXT_BYTES ? json : null;
    }

    private enum Field
    {
        BODY, GROUP_NAME
    }

    /** The longest whole-character prefix of the field with which the JSON fits, or null when none does. */
    private String shortenToFit(final Field field)
    {
        final String value = get(field);
        if (value == null || serialize().length <= MAX_PLAINTEXT_BYTES)
        {
            return value;
        }
        // The JSON grows with the prefix, so the longest that fits is searched by halves: the most characters known
        // to fit (lo) and the most there can be (hi; a character is at least one char, and the whole value does not
        // fit).
        int lo = 0;
        int hi = value.length() - 1;
        while (lo < hi)
        {
            final int mid = lo + (hi - lo + 1) / 2;
            set(field, value.substring(0, MessageSplitter.wholeCharactersEnd(value, mid)));
            if (serialize().length <= MAX_PLAINTEXT_BYTES)
            {
                lo = mid;
            }
            else
            {
                hi = mid - 1;
            }
        }
        final String kept = lo > 0 ? value.substring(0, MessageSplitter.wholeCharactersEnd(value, lo)) : null;
        set(field, kept);
        return kept;
    }

    private String get(final Field field)
    {
        return (field == Field.BODY) ? body : groupName;
    }

    private void set(final Field field, final String value)
    {
        if (field == Field.BODY)
        {
            body = value;
        }
        else
        {
            groupName = value;
        }
    }

    private byte[] serialize()
    {
        final StringBuilder json = new StringBuilder(256);
        json.append("{\"v\":").append(VERSION);
        appendString(json, "k", kind);
        appendString(json, "b", body);
        appendString(json, "rk", reactedKind);
        appendString(json, "e", emoji);
        appendString(json, "n", senderName);
        appendString(json, "g", groupName);
        appendString(json, "gid", groupId);
        appendString(json, "gp", groupPeerKey);
        json.append(",\"ts\":").append(ts);
        appendString(json, "h", eventKey);
        if (mention != null)
        {
            json.append(",\"m\":").append((int) mention);
        }
        if (albumId != null)
        {
            appendString(json, "al", albumId);
            json.append(",\"an\":").append(albumCount);
            json.append(",\"av\":").append(albumVideos);
            appendString(json, "ac", albumCaption);
        }
        if (forwardName != null)
        {
            appendString(json, "fn", forwardName);
            appendString(json, "fc", forwardCaption);
        }
        if (forumTopicId != null)
        {
            appendString(json, "tid", forumTopicId);
            appendString(json, "tt", forumTopicTitle);
        }
        json.append('}');
        return json.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void appendString(final StringBuilder json, final String name, final String value)
    {
        if (value == null)
        {
            return;
        }
        json.append(",\"").append(name).append("\":");
        quote(json, value);
    }

    /**
     * A JSON string as Python writes it with ensure_ascii=false: quote, backslash and the control characters
     * escaped, everything else as it is. A lone surrogate, which UTF-8 cannot carry, becomes U+FFFD.
     */
    static void quote(final StringBuilder out, final String value)
    {
        out.append('"');
        for (int i = 0; i < value.length(); i++)
        {
            final char c = value.charAt(i);
            switch (c)
            {
                case '"':
                    out.append("\\\"");
                    break;
                case '\\':
                    out.append("\\\\");
                    break;
                case '\n':
                    out.append("\\n");
                    break;
                case '\r':
                    out.append("\\r");
                    break;
                case '\t':
                    out.append("\\t");
                    break;
                case '\b':
                    out.append("\\b");
                    break;
                case '\f':
                    out.append("\\f");
                    break;
                default:
                    if (c < 0x20)
                    {
                        out.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    }
                    else if (Character.isHighSurrogate(c) && i + 1 < value.length()
                             && Character.isLowSurrogate(value.charAt(i + 1)))
                    {
                        out.append(c).append(value.charAt(i + 1));
                        i++;
                    }
                    else if (Character.isSurrogate(c))
                    {
                        out.append('\uFFFD');
                    }
                    else
                    {
                        out.append(c);
                    }
                    break;
            }
        }
        out.append('"');
    }

    /**
     * The preview in this plaintext, or null when it is not a version 1 preview of a known kind. Fields this
     * client does not know, and fields of the wrong type, are ignored.
     */
    static PushPreviewPayload parse(final byte[] utf8)
    {
        if (utf8 == null)
        {
            return null;
        }
        final Map<String, Object> fields;
        try
        {
            fields = new JsonObjectReader(new String(utf8, StandardCharsets.UTF_8)).readObject();
        }
        catch (IllegalArgumentException e)
        {
            return null;
        }
        final Object version = fields.get("v");
        final Object kind = fields.get("k");
        if (!(version instanceof Long) || (Long) version != VERSION || !(kind instanceof String))
        {
            return null;
        }
        final String k = (String) kind;
        if (!KIND_REACTION.equals(k) && !isMessageKind(k) && !KIND_CALL.equals(k))
        {
            return null;
        }
        final PushPreviewPayload p = new PushPreviewPayload(k);
        p.body = string(fields, "b");
        p.reactedKind = KIND_REACTION.equals(k) ? string(fields, "rk") : null;
        p.emoji = KIND_REACTION.equals(k) ? string(fields, "e") : null;
        p.senderName = string(fields, "n");
        p.groupName = string(fields, "g");
        final String gid = string(fields, "gid");
        p.groupId = (gid != null && PushPreviewCrypto.unhex(gid, PushPreviewCrypto.CHAT_ID_BYTES) != null)
                    ? gid.toUpperCase(Locale.ROOT) : null;
        final String gp = string(fields, "gp");
        p.groupPeerKey = isHex64(gp) ? gp.toUpperCase(Locale.ROOT) : null;
        final Object ts = fields.get("ts");
        p.ts = (ts instanceof Long) ? (Long) ts : 0L;
        p.eventKey = string(fields, "h");
        final Object m = fields.get("m");
        // Only 1 is a mention; any other number says none, and a field of no group event is dropped.
        p.mention = ((m instanceof Long) && (p.groupId != null)) ? (((Long) m == 1L) ? 1 : 0) : null;
        // KHANDAQ (owner task 4): an album's fields, all of them sound or none.
        final String al = string(fields, "al");
        final Object an = fields.get("an");
        final Object av = fields.get("av");
        if ((al != null) && (al.length() == 16) && (MediaAlbum.unhex(al) != null) && (an instanceof Long)
            && (av instanceof Long) && ((Long) an >= MediaAlbum.MIN_COUNT) && ((Long) an <= MediaAlbum.MAX_COUNT)
            && ((Long) av >= 0) && ((Long) av <= (Long) an))
        {
            p.albumId = al.toLowerCase(Locale.ROOT);
            p.albumCount = (int) (long) (Long) an;
            p.albumVideos = (int) (long) (Long) av;
            p.albumCaption = string(fields, "ac");
        }
        // KHANDAQ (15.12.2026, docs/PUSH_PREVIEWS.md): a forwarded file's line, fn "" for one that names nobody.
        final Object fn = fields.get("fn");
        if ((fn instanceof String) && !KIND_TEXT.equals(k) && !KIND_REACTION.equals(k))
        {
            p.forwardName = (String) fn;
            p.forwardCaption = string(fields, "fc");
        }
        // KHANDAQ (GRP-16, rule 37): the topic of an event of a group; tt with tid only, neither in a person's chat.
        final Object tid = fields.get("tid");
        if ((tid instanceof String) && ForumTopicRules.isTopicId((String) tid) && (p.groupId != null))
        {
            p.forumTopicId = (String) tid;
            p.forumTopicTitle = string(fields, "tt");
        }
        if (KIND_CALL.equals(k))
        {
            // A call says who calls and nothing else: no words, and a group call does not wake, so whatever a
            // sender put besides is left out rather than shown under "Incoming call".
            p.body = null;
            p.groupName = null;
            p.groupId = null;
            p.groupPeerKey = null;
            p.albumId = null;
            p.forwardName = null;
            p.forwardCaption = null;
            p.forumTopicId = null;
            p.forumTopicTitle = null;
        }
        return p;
    }

    private static String string(final Map<String, Object> fields, final String name)
    {
        final Object value = fields.get(name);
        return (value instanceof String) ? nonEmpty((String) value) : null;
    }

    private static String nonEmpty(final String value)
    {
        return (value == null || value.isEmpty()) ? null : value;
    }

    private static boolean isHex64(final String hex)
    {
        return PushPreviewCrypto.unhex(hex, 32) != null;
    }

    private static boolean contains(final String[] values, final String value)
    {
        for (final String candidate : values)
        {
            if (candidate.equals(value))
            {
                return true;
            }
        }
        return false;
    }

    /**
     * Reads one JSON object: its string and integer members are kept, any other value is read and dropped. Strict
     * about the syntax, since the input authenticated and a malformed one is a bug of its sender.
     */
    private static final class JsonObjectReader
    {
        private static final int MAX_DEPTH = 16;
        private final String text;
        private int pos;

        JsonObjectReader(final String text)
        {
            this.text = text;
        }

        Map<String, Object> readObject()
        {
            skipSpace();
            final Map<String, Object> fields = new HashMap<>();
            expect('{');
            skipSpace();
            if (peek() == '}')
            {
                pos++;
            }
            else
            {
                while (true)
                {
                    skipSpace();
                    final String name = readString();
                    skipSpace();
                    expect(':');
                    fields.put(name, readValue(1));
                    skipSpace();
                    final char c = next();
                    if (c == '}')
                    {
                        break;
                    }
                    if (c != ',')
                    {
                        throw new IllegalArgumentException("expected , or }");
                    }
                }
            }
            skipSpace();
            if (pos != text.length())
            {
                throw new IllegalArgumentException("trailing data");
            }
            return fields;
        }

        /** A string or an integer as itself, anything else read and returned as null. */
        private Object readValue(final int depth)
        {
            if (depth > MAX_DEPTH)
            {
                throw new IllegalArgumentException("too deep");
            }
            skipSpace();
            final char c = peek();
            if (c == '"')
            {
                return readString();
            }
            if (c == '{' || c == '[')
            {
                skipContainer(depth);
                return null;
            }
            if (c == '-' || (c >= '0' && c <= '9'))
            {
                return readNumber();
            }
            if (text.startsWith("true", pos))
            {
                pos += 4;
                return null;
            }
            if (text.startsWith("false", pos))
            {
                pos += 5;
                return null;
            }
            if (text.startsWith("null", pos))
            {
                pos += 4;
                return null;
            }
            throw new IllegalArgumentException("unexpected value");
        }

        private void skipContainer(final int depth)
        {
            final char open = next();
            final char close = (open == '{') ? '}' : ']';
            skipSpace();
            if (peek() == close)
            {
                pos++;
                return;
            }
            while (true)
            {
                if (open == '{')
                {
                    skipSpace();
                    readString();
                    skipSpace();
                    expect(':');
                }
                readValue(depth + 1);
                skipSpace();
                final char c = next();
                if (c == close)
                {
                    return;
                }
                if (c != ',')
                {
                    throw new IllegalArgumentException("expected , or " + close);
                }
            }
        }

        /** An integer as a Long; a number with a fraction or an exponent, or one out of range, as null. */
        private Object readNumber()
        {
            final int start = pos;
            if (peek() == '-')
            {
                pos++;
            }
            boolean integral = true;
            boolean digits = false;
            while (pos < text.length())
            {
                final char c = text.charAt(pos);
                if (c >= '0' && c <= '9')
                {
                    digits = true;
                }
                else if (c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-')
                {
                    integral = false;
                }
                else
                {
                    break;
                }
                pos++;
            }
            if (!digits)
            {
                throw new IllegalArgumentException("bad number");
            }
            if (!integral)
            {
                return null;
            }
            try
            {
                return Long.parseLong(text.substring(start, pos));
            }
            catch (NumberFormatException e)
            {
                return null;
            }
        }

        private String readString()
        {
            expect('"');
            final StringBuilder out = new StringBuilder();
            while (true)
            {
                final char c = next();
                if (c == '"')
                {
                    return out.toString();
                }
                if (c < 0x20)
                {
                    throw new IllegalArgumentException("control character in a string");
                }
                if (c != '\\')
                {
                    out.append(c);
                    continue;
                }
                final char escaped = next();
                switch (escaped)
                {
                    case '"':
                    case '\\':
                    case '/':
                        out.append(escaped);
                        break;
                    case 'b':
                        out.append('\b');
                        break;
                    case 'f':
                        out.append('\f');
                        break;
                    case 'n':
                        out.append('\n');
                        break;
                    case 'r':
                        out.append('\r');
                        break;
                    case 't':
                        out.append('\t');
                        break;
                    case 'u':
                        if (pos + 4 > text.length())
                        {
                            throw new IllegalArgumentException("short unicode escape");
                        }
                        int code = 0;
                        for (int i = 0; i < 4; i++)
                        {
                            final int digit = Character.digit(text.charAt(pos + i), 16);
                            if (digit < 0)
                            {
                                throw new IllegalArgumentException("bad unicode escape");
                            }
                            code = (code << 4) | digit;
                        }
                        pos += 4;
                        out.append((char) code);
                        break;
                    default:
                        throw new IllegalArgumentException("bad escape");
                }
            }
        }

        private void expect(final char wanted)
        {
            if (next() != wanted)
            {
                throw new IllegalArgumentException("expected " + wanted);
            }
        }

        private char next()
        {
            if (pos >= text.length())
            {
                throw new IllegalArgumentException("unexpected end");
            }
            return text.charAt(pos++);
        }

        private char peek()
        {
            if (pos >= text.length())
            {
                throw new IllegalArgumentException("unexpected end");
            }
            return text.charAt(pos);
        }

        private void skipSpace()
        {
            while (pos < text.length())
            {
                final char c = text.charAt(pos);
                if (c != ' ' && c != '\t' && c != '\n' && c != '\r')
                {
                    break;
                }
                pos++;
            }
        }
    }
}
