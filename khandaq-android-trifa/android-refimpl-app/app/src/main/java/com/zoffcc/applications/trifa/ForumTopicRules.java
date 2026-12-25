package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md section 12): the wire of the topics inside a group, as its reference
 * tools/topics/build_topic_vectors.py reads and writes it and tools/topics/topic_vectors.json holds it: the block that
 * every message of a topic opens with (12.2), the event that opens, renames, closes or reopens one (12.3), the topic
 * that the id of a file carries (12.4) and where a message stands (12.8). A text is read by its code points, as the
 * reference reads it. Nothing of Android is in here.
 */
final class ForumTopicRules
{
    static final String BLOCK_PREFIX = "[KQ|t|";
    static final String EVENT_PREFIX = "[KQ|tc|";
    /** The digits of a topic id in a text: 16 of 0 to 9 and a to f, not all 0. */
    static final int ID_DIGITS = 16;
    static final int TITLE_MAX_BYTES = 128;
    static final int ICON_MAX_BYTES = 64;
    static final int AT_MAX_DIGITS = 20;

    static final String OP_NEW = "new";
    static final String OP_EDIT = "edit";
    static final String OP_CLOSE = "close";
    static final String OP_OPEN = "open";

    /** Where a private message stands (rule 33): in no topic, nor in General. */
    static final String NONE = "none";
    /** Where a message that names no topic stands. */
    static final String GENERAL = "general";

    /** The kinds of a message of a group as rule 33 tells them apart. */
    enum Kind
    {
        TEXT,
        FILE,
        /** The caption of a photo or an album. */
        CAPTION,
        /** The line of a forwarded file. */
        FORWARD_LINE,
        EDIT,
        REACTION,
        DELETION
    }

    private static final String ZERO_ID = "0000000000000000";
    private static final String ICON_ASCII = "#*0123456789";
    private static final int FILE_ID_BYTES = 32;
    /** The topic tag of a file alone (rule 12): "KQT" and version 1. */
    private static final byte[] TOPIC_TAG = {0x4B, 0x51, 0x54, 0x01};
    /** Rule 13: the bit of the flags that says a tag carries a topic, the flags' byte, and where the id stands. */
    private static final int ALBUM_TOPIC_BIT = 0x04;
    private static final int ALBUM_FLAGS_AT = 15;
    private static final int ALBUM_TOPIC_AT = 16;
    private static final int FORWARD_TOPIC_BIT = 0x01;
    private static final int FORWARD_FLAGS_AT = 13;
    private static final int FORWARD_TOPIC_AT = 14;
    private static final int CIRCLE_TOPIC_BIT = 0x02;
    private static final int CIRCLE_FLAGS_AT = 10;
    private static final int CIRCLE_TOPIC_AT = 20;
    private static final int TOPIC_ID_BYTES = 8;

    private ForumTopicRules()
    {
    }

    // ---- the block (12.2) ----

    /** What a text says of its block (rule 4). */
    static final class Block
    {
        /** The topic, 16 small hex digits; null when the text opens with no block. */
        @Nullable
        final String topic;
        /** The first check that fails, as the vectors name it (prefix, length, hex, zero); null when it reads. */
        @Nullable
        final String reason;
        /** What follows the block and the line feed right after it; the text whole when it opens with none. */
        final String rest;

        private Block(@Nullable final String topic, @Nullable final String reason, final String rest)
        {
            this.topic = topic;
            this.reason = reason;
            this.rest = rest;
        }
    }

    /**
     * Rule 4: a text is of a topic when it starts with "[KQ|t|", then exactly 16 characters of 0 to 9 and a to f, not
     * all 0, then "]". Anything else is no block, and the text is read whole.
     */
    static Block readBlock(@Nullable final String text)
    {
        final String whole = (text == null) ? "" : text;
        if (!whole.startsWith(BLOCK_PREFIX))
        {
            return new Block(null, "prefix", whole);
        }
        // By code points, as the reference counts them: 16 after the prefix, and "]" the next one.
        int at = BLOCK_PREFIX.length();
        int digits = 0;
        boolean hex = true;
        while ((digits < ID_DIGITS) && (at < whole.length()))
        {
            final int c = whole.codePointAt(at);
            hex &= isIdDigit(c);
            at += Character.charCount(c);
            digits++;
        }
        if ((digits < ID_DIGITS) || (at >= whole.length()) || (whole.charAt(at) != ']'))
        {
            return new Block(null, "length", whole);
        }
        if (!hex)
        {
            return new Block(null, "hex", whole);
        }
        final String topic = whole.substring(BLOCK_PREFIX.length(), at);
        if (ZERO_ID.equals(topic))
        {
            return new Block(null, "zero", whole);
        }
        int rest = at + 1;
        if ((rest < whole.length()) && (whole.charAt(rest) == '\n'))
        {
            rest++;
        }
        return new Block(topic, null, whole.substring(rest));
    }

    /** The text without its block, as every reader reads it (rule 4); the text as it is when it opens with none. */
    @Nullable
    static String withoutBlock(@Nullable final String text)
    {
        if (text == null)
        {
            return null;
        }
        final Block block = readBlock(text);
        return (block.topic == null) ? text : block.rest;
    }

    /**
     * The block that {@code text} opens with, as the text holds it: its 23 characters, and the line feed right after
     * them when one is there (rule 4); "" for a text that opens with none. What follows it is the rest.
     */
    static String blockOf(@Nullable final String text)
    {
        if (text == null)
        {
            return "";
        }
        final Block block = readBlock(text);
        return (block.topic == null) ? "" : text.substring(0, text.length() - block.rest.length());
    }

    /** Rule 1: the block of {@code topic}, its line feed with it; "" for null, as General writes none (rule 2). */
    static String blockFor(@Nullable final String topic)
    {
        return (topic == null) ? "" : writeBlock(topic, "");
    }

    /** Rule 1: the block of {@code topic}, its line feed, then the message as it is written without one. */
    static String writeBlock(final String topic, final String text)
    {
        if (!isTopicId(topic))
        {
            throw new IllegalArgumentException("no topic id: " + topic);
        }
        return BLOCK_PREFIX + topic + "]\n" + text;
    }

    /** A topic id as a text writes it: 16 small hex digits, not all 0. */
    static boolean isTopicId(@Nullable final String id)
    {
        if ((id == null) || (id.length() != ID_DIGITS) || ZERO_ID.equals(id))
        {
            return false;
        }
        for (int i = 0; i < id.length(); i++)
        {
            if (!isIdDigit(id.charAt(i)))
            {
                return false;
            }
        }
        return true;
    }

    private static boolean isIdDigit(final int c)
    {
        return ((c >= '0') && (c <= '9')) || ((c >= 'a') && (c <= 'f'));
    }

    /**
     * Rule 5: whether a search that found {@code text} by {@code needle} (SQLite's LIKE: a part of the text, ASCII
     * letters of either case) finds it by more than its block. A text that opens with no block is found as it was.
     */
    static boolean findsOutsideBlock(@Nullable final String text, @Nullable final String needle)
    {
        final Block block = readBlock(text);
        if ((block.topic == null) || (needle == null))
        {
            return true;
        }
        return asciiLower(block.rest).contains(asciiLower(needle));
    }

    /**
     * Rule 10 (docs/CHAT-SEARCH.md section 2, rule 2, for both searches): whether a search that found {@code text} by
     * {@code needle} (SQLite's LIKE, as above) finds an event not taken by the sentence that it shows after its head
     * (MessageReplyHelper.readableBody), never by the head. A text that is no event (rule 7) is found as it was; an
     * event taken is found by nothing, by its row.
     */
    static boolean findsEventBySentence(@Nullable final String text, @Nullable final String needle)
    {
        if ((needle == null) || (readEvent(text).event == null))
        {
            return true;
        }
        final String sentence = MessageReplyHelper.textAfterUnknownMarkup(text);
        return (sentence != null) && asciiLower(sentence).contains(asciiLower(needle));
    }

    private static String asciiLower(final String s)
    {
        final StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++)
        {
            final char c = s.charAt(i);
            out.append(((c >= 'A') && (c <= 'Z')) ? (char) (c + ('a' - 'A')) : c);
        }
        return out.toString();
    }

    // ---- the event (12.3) ----

    /** What an event says (rule 6). */
    static final class Event
    {
        final String topic;
        final String op;
        /** When it was made, in Unix seconds, unsigned: compare it with Long.compareUnsigned. */
        final long at;
        /** The icon, "" for none; always "" for close and open. */
        final String icon;
        /** The title of new and edit; null for close and open. */
        @Nullable
        final String title;

        Event(final String topic, final String op, final long at, final String icon, @Nullable final String title)
        {
            this.topic = topic;
            this.op = op;
            this.at = at;
            this.icon = icon;
            this.title = title;
        }
    }

    /** A text read as an event: the event, or why it is none. */
    static final class EventRead
    {
        @Nullable
        final Event event;
        /** The first check that fails (prefix, end, fields, id, op, at, icon, title); null for an event. */
        @Nullable
        final String reason;

        private EventRead(@Nullable final Event event, @Nullable final String reason)
        {
            this.event = event;
            this.reason = reason;
        }
    }

    /**
     * Rule 7: a text is an event when it starts with "[KQ|tc|" and what stands between its "[KQ|" and its first "]" is
     * 6 fields split by "|", each as rule 6 says. What follows the "]" is not read, and a text that opens with a block
     * is never one.
     */
    static EventRead readEvent(@Nullable final String text)
    {
        if ((text == null) || !text.startsWith(EVENT_PREFIX))
        {
            return new EventRead(null, "prefix");
        }
        final int end = text.indexOf(']');
        if (end < 0)
        {
            return new EventRead(null, "end");
        }
        final String[] fields = text.substring("[KQ|".length(), end).split("\\|", -1);
        if (fields.length != 6)
        {
            return new EventRead(null, "fields");
        }
        final String topic = fields[1];
        final String op = fields[2];
        final String icon = fields[4];
        final String title64 = fields[5];
        if (!isTopicId(topic))
        {
            return new EventRead(null, "id");
        }
        if (!isOp(op))
        {
            return new EventRead(null, "op");
        }
        final Long at = readAt(fields[3]);
        if (at == null)
        {
            return new EventRead(null, "at");
        }
        if (names(op))
        {
            if (!iconOk(icon))
            {
                return new EventRead(null, "icon");
            }
            final byte[] raw = unb64(title64);
            final String title = (raw == null) ? null : title(raw);
            if (title == null)
            {
                return new EventRead(null, "title");
            }
            return new EventRead(new Event(topic, op, at, icon, title), null);
        }
        if (!icon.isEmpty())
        {
            return new EventRead(null, "icon");
        }
        if (!title64.isEmpty())
        {
            return new EventRead(null, "title");
        }
        return new EventRead(new Event(topic, op, at, "", null), null);
    }

    /**
     * Rule 6: an event, its line feed and its sentence. Close and open carry no icon and no title; their sentence holds
     * {@code heldTitle}, the title this device holds, or {@code unnamed} with none. {@code template} is the line of
     * section 7 for the op in the writer's language, "%1" where the title goes.
     */
    static String writeEvent(final String topic, final String op, final long at, final String icon,
                             @Nullable final String title, final String template, final String unnamed,
                             @Nullable final String heldTitle)
    {
        if (!isTopicId(topic) || !isOp(op))
        {
            throw new IllegalArgumentException("no event: " + topic + " " + op);
        }
        final boolean naming = names(op);
        if (naming && ((title == null) || !iconOk(icon) || (title(title.getBytes(StandardCharsets.UTF_8)) == null)))
        {
            throw new IllegalArgumentException("no title or no icon of an event");
        }
        final String block = EVENT_PREFIX + topic + "|" + op + "|" + Long.toUnsignedString(at) + "|"
                             + (naming ? icon : "") + "|" + (naming ? b64(title.getBytes(StandardCharsets.UTF_8)) : "")
                             + "]";
        return block + "\n" + sentence(template, naming ? title : heldTitle, unnamed);
    }

    /**
     * Rule 6: the sentence of an event for an older client: the title, or {@code unnamed} with none, with "[KQ/end]"
     * taken out until none is left, where the template says "%1".
     */
    static String sentence(final String template, @Nullable final String title, final String unnamed)
    {
        String name = (title != null) ? title : unnamed;
        while (name.contains(MessageReplyHelper.FOOTER))
        {
            name = name.replace(MessageReplyHelper.FOOTER, "");
        }
        return template.replace("%1", name);
    }

    /** Whether an op names a topic: new and edit carry its icon and its title. */
    static boolean names(final String op)
    {
        return OP_NEW.equals(op) || OP_EDIT.equals(op);
    }

    private static boolean isOp(final String op)
    {
        return OP_NEW.equals(op) || OP_EDIT.equals(op) || OP_CLOSE.equals(op) || OP_OPEN.equals(op);
    }

    /** {@code at}: 1 to 20 ASCII digits, the first not 0, below 2^64; else null. */
    @Nullable
    private static Long readAt(final String text)
    {
        if ((text.length() < 1) || (text.length() > AT_MAX_DIGITS) || (text.charAt(0) == '0'))
        {
            return null;
        }
        for (int i = 0; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if ((c < '0') || (c > '9'))
            {
                return null;
            }
        }
        try
        {
            return Long.parseUnsignedLong(text);
        }
        catch (NumberFormatException pastSixtyFourBits)
        {
            return null;
        }
    }

    /**
     * An icon as the text holds it: empty, or at most 64 bytes in UTF-8 of code points that are no control character
     * and no U+FFFD, one of them at least U+0080, each one below U+0080 one of # * 0 to 9 (a keycap).
     */
    static boolean iconOk(final String icon)
    {
        if (icon.isEmpty())
        {
            return true;
        }
        if (icon.getBytes(StandardCharsets.UTF_8).length > ICON_MAX_BYTES)
        {
            return false;
        }
        boolean wide = false;
        for (int i = 0; i < icon.length(); )
        {
            final int c = icon.codePointAt(i);
            i += Character.charCount(c);
            if (isControl(c) || (c == 0xFFFD) || ((c >= 0xD800) && (c <= 0xDFFF)))
            {
                return false;
            }
            if (c >= 0x80)
            {
                wide = true;
            }
            else if (ICON_ASCII.indexOf(c) < 0)
            {
                return false;
            }
        }
        return wide;
    }

    /** A title's bytes as a title: 1 to 128 bytes of valid UTF-8 with no control character; else null. */
    @Nullable
    static String title(final byte[] raw)
    {
        if ((raw.length < 1) || (raw.length > TITLE_MAX_BYTES) || !validUtf8(raw))
        {
            return null;
        }
        final String title = new String(raw, StandardCharsets.UTF_8);
        for (int i = 0; i < title.length(); )
        {
            final int c = title.codePointAt(i);
            i += Character.charCount(c);
            if (isControl(c))
            {
                return null;
            }
        }
        return title;
    }

    /** Unicode category Cc: U+0000 to U+001F and U+007F to U+009F. */
    private static boolean isControl(final int c)
    {
        return (c < 0x20) || ((c >= 0x7F) && (c <= 0x9F));
    }

    /**
     * UTF-8 as Unicode says it is well formed (its table 3-7), the way the reference's decoder takes it: no overlong
     * form, no surrogate, nothing past U+10FFFF, no sequence cut short. The same on every runtime.
     */
    static boolean validUtf8(final byte[] b)
    {
        int i = 0;
        while (i < b.length)
        {
            final int b0 = b[i] & 0xFF;
            if (b0 < 0x80)
            {
                i++;
                continue;
            }
            final int more;
            int low = 0x80;
            int high = 0xBF;
            if ((b0 >= 0xC2) && (b0 <= 0xDF))
            {
                more = 1;
            }
            else if (b0 == 0xE0)
            {
                more = 2;
                low = 0xA0;
            }
            else if (((b0 >= 0xE1) && (b0 <= 0xEC)) || (b0 == 0xEE) || (b0 == 0xEF))
            {
                more = 2;
            }
            else if (b0 == 0xED)
            {
                more = 2;
                high = 0x9F;
            }
            else if (b0 == 0xF0)
            {
                more = 3;
                low = 0x90;
            }
            else if ((b0 >= 0xF1) && (b0 <= 0xF3))
            {
                more = 3;
            }
            else if (b0 == 0xF4)
            {
                more = 3;
                high = 0x8F;
            }
            else
            {
                return false;
            }
            if (i + more >= b.length)
            {
                return false;
            }
            for (int k = 1; k <= more; k++)
            {
                final int bk = b[i + k] & 0xFF;
                final int lo = (k == 1) ? low : 0x80;
                final int hi = (k == 1) ? high : 0xBF;
                if ((bk < lo) || (bk > hi))
                {
                    return false;
                }
            }
            i += more + 1;
        }
        return true;
    }

    /** base64url without padding (RFC 4648 section 5). */
    static String b64(final byte[] raw)
    {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    /** Unpadded base64url, canonical: what encodes back to the same characters; else null. */
    @Nullable
    static byte[] unb64(final String text)
    {
        for (int i = 0; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            final boolean letter = ((c >= 'A') && (c <= 'Z')) || ((c >= 'a') && (c <= 'z'));
            if (!letter && !((c >= '0') && (c <= '9')) && (c != '-') && (c != '_'))
            {
                return null;
            }
        }
        if ((text.length() % 4) == 1)
        {
            return null;
        }
        final byte[] raw;
        try
        {
            raw = Base64.getUrlDecoder().decode(text);
        }
        catch (IllegalArgumentException notBase64)
        {
            return null;
        }
        return b64(raw).equals(text) ? raw : null;
    }

    // ---- the files (12.4) ----

    /**
     * Rule 14: the topic that a file of a group stands in by its id: in a topic tag ("KQT", version 1, the id not all
     * 0), or in a tag that reads as its document says (ForwardLine.read, which reads album, forward and circle tags as
     * their documents do) with the bit of rule 13 set and an id there that is not all 0. Null for General: any other
     * id, a topic tag of another version too, and every id outside a group (a person's chat, Saved Messages).
     */
    @Nullable
    static String fileTopic(@Nullable final String fileIdHex, final boolean group)
    {
        if (!group)
        {
            return null;
        }
        final byte[] id = ForwardLine.bytes(fileIdHex);
        if ((id == null) || (id.length != FILE_ID_BYTES))
        {
            return null;
        }
        int at = -1;
        if ((id[0] == TOPIC_TAG[0]) && (id[1] == TOPIC_TAG[1]) && (id[2] == TOPIC_TAG[2]) && (id[3] == TOPIC_TAG[3]))
        {
            at = 4;
        }
        else
        {
            final String kind = ForwardLine.read(fileIdHex).kind;
            if ("album".equals(kind) && ((id[ALBUM_FLAGS_AT] & ALBUM_TOPIC_BIT) != 0))
            {
                at = ALBUM_TOPIC_AT;
            }
            else if ("forward".equals(kind) && ((id[FORWARD_FLAGS_AT] & FORWARD_TOPIC_BIT) != 0))
            {
                at = FORWARD_TOPIC_AT;
            }
            else if ("circle".equals(kind) && ((id[CIRCLE_FLAGS_AT] & CIRCLE_TOPIC_BIT) != 0))
            {
                at = CIRCLE_TOPIC_AT;
            }
        }
        if (at < 0)
        {
            return null;
        }
        final StringBuilder topic = new StringBuilder(ID_DIGITS);
        for (int i = at; i < at + TOPIC_ID_BYTES; i++)
        {
            topic.append(Character.forDigit((id[i] >> 4) & 0x0F, 16)).append(Character.forDigit(id[i] & 0x0F, 16));
        }
        return ZERO_ID.contentEquals(topic) ? null : topic.toString();
    }

    /**
     * Rules 12 and 13: the id that a file of ours takes in the topic {@code topic}, made from the id that it would take
     * in General, which reads as its document says (ForwardLine.read). An album's item keeps its tag, with bit 2 of its
     * flags and the topic in bytes 16 to 23; a forwarded file keeps its tag, with bit 0 of byte 13 and the topic in
     * bytes 14 to 21; a circle keeps its tag, with bit 1 of its flags and the topic in bytes 20 to 27. Any other id
     * becomes the topic tag: "KQT", version 1, the topic, and the 20 bytes the id ends with, as random as it was made.
     * The id as it is for no topic (General), for one that is no topic id and for an id that is not 32 bytes of hex.
     * Upper-case hex, as the rows keep the id of a file.
     */
    static String fileIdIn(@Nullable final String idHex, @Nullable final String topic)
    {
        final byte[] id = ForwardLine.bytes(idHex);
        if (!isTopicId(topic) || (id == null) || (id.length != FILE_ID_BYTES))
        {
            return idHex;
        }
        final String kind = ForwardLine.read(idHex).kind;
        final int at;
        if ("album".equals(kind))
        {
            id[ALBUM_FLAGS_AT] |= ALBUM_TOPIC_BIT;
            at = ALBUM_TOPIC_AT;
        }
        else if ("forward".equals(kind))
        {
            id[FORWARD_FLAGS_AT] |= FORWARD_TOPIC_BIT;
            at = FORWARD_TOPIC_AT;
        }
        else if ("circle".equals(kind))
        {
            id[CIRCLE_FLAGS_AT] |= CIRCLE_TOPIC_BIT;
            at = CIRCLE_TOPIC_AT;
        }
        else
        {
            System.arraycopy(TOPIC_TAG, 0, id, 0, TOPIC_TAG.length);
            at = TOPIC_TAG.length;
        }
        System.arraycopy(ForwardLine.bytes(topic), 0, id, at, TOPIC_ID_BYTES);
        return ForwardLine.hex(id);
    }

    // ---- where a message stands (12.8) ----

    /** A message of a group as rule 33 reads it. */
    static final class Message
    {
        boolean isPrivate;
        Kind kind = Kind.TEXT;
        /** Its text: a text's, a caption's, a line's. */
        @Nullable
        String text;
        /** A file's id; a caption's and a line's, that of their file. */
        @Nullable
        String fileId;
        /** An edit, a reaction, a deletion: where the message they name stands. */
        @Nullable
        String targetStandsIn;
        /** A reply whose quoted message is here: where that one stands; null for none here, and for no reply. */
        @Nullable
        String quotedStandsIn;
    }

    /**
     * Rule 33: where a message of the group stands, by the first of these that applies: none for a private message; an
     * edit, a deletion, a reaction where the message that they name stands; a file in the topic of its id, else in
     * General, and its caption or its line where it stands; an event in the topic that it names; a reply where the
     * message that it quotes stands, when that message is here; a text in the topic of its block, else in General.
     * Returns {@link #NONE}, {@link #GENERAL} or the topic id.
     */
    static String standsIn(final Message message)
    {
        if (message.isPrivate)
        {
            return NONE;
        }
        switch (message.kind)
        {
            case EDIT:
            case REACTION:
            case DELETION:
                return (message.targetStandsIn == null) ? GENERAL : message.targetStandsIn;
            case FILE:
            case CAPTION:
            case FORWARD_LINE:
            {
                final String topic = fileTopic(message.fileId, true);
                return (topic == null) ? GENERAL : topic;
            }
            default:
                break;
        }
        final EventRead event = readEvent(message.text);
        if (event.event != null)
        {
            return event.event.topic;
        }
        if (message.quotedStandsIn != null)
        {
            return message.quotedStandsIn;
        }
        final Block block = readBlock(message.text);
        return (block.topic == null) ? GENERAL : block.topic;
    }
}
