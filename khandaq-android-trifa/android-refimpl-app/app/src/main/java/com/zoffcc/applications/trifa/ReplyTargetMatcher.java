package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;

/**
 * KHANDAQ (inbox #46): the message of the chat on screen that the quote over a reply names. A reply's header
 * (MessageReplyHelper) names it by the replier's row id, the key tail of its author, its time and its words. Only the
 * replier's phone knows that row id (KHANDAQ #197), so on every other device the message is found by the rest:
 * <ul>
 * <li>its time: the time it was sent or the time it arrived here, whichever is nearer. A message that came late
 * (offline, history sync) is dated by its arrival on one device and by its sending on another;</li>
 * <li>its author: in a chat with one person every row carries the person's key (Message.tox_friendpubkey), so the
 * author is the person for what came in and us for what we sent. The tail used to be compared with the person's key
 * on every row, and a reply that came from the other side named no message: the tap on its quote did nothing;</li>
 * <li>its words, which the quote carries (cut with an ellipsis past 200 characters on every client): the same words
 * still name the message when two devices date it further apart than {@link #SAME_TIME_MS}. A photo or a video says
 * the words of the caption the chat shows under it (inbox #109), as the quote of a reply to it does.</li>
 * </ul>
 * The words outrank the author, and the author outranks a message of someone else at the same time; among equals the
 * nearest time wins.
 */
final class ReplyTargetMatcher
{
    /** How far apart two devices may date one message (the slack ReplyTargetTombstones allows as well). */
    static final long SAME_TIME_MS = ReplyTargetTombstones.WINDOW_MS;
    /** How far from the quoted time a message that says the quoted words may be dated and still be the one quoted. */
    static final long SAME_WORDS_MS = 14L * 24L * 60L * 60L * 1000L;
    /**
     * The clients cut a quote at 199 characters and add an ellipsis (desktop: fewer when 600 bytes come first, never
     * under about 150). A shorter quote that ends with one is the message's own ellipsis, not a cut.
     */
    static final int SHORTEST_CUT_QUOTE = 100;
    private static final char ELLIPSIS = '…';

    /** One message of the chat as a reply's header can name it. */
    static final class Row
    {
        final long rowId;
        final long sentMs;
        final long receivedMs;
        /** The key tail of who wrote it (MessageReplyHelper.pubkeyTail), "" when unknown. */
        final String authorTail;
        /** The message's text as stored, read into words only for a message near the quoted time. */
        @Nullable
        private final String storedText;
        /** The text as stored that a photo or a video shows as its caption, looked up as late. */
        @Nullable
        private final Supplier<String> captionText;
        private final boolean groupText;
        /** KHANDAQ (B1): a text edited since it came. */
        private final boolean textEdited;
        /** KHANDAQ (B1): whether the caption {@link #captionText} gives was edited, looked up as late. */
        @Nullable
        private final BooleanSupplier captionEdited;
        @Nullable
        private String words;
        private boolean wordsRead;

        /** A message whose words are known: null for a message a quote names by a label (a file). */
        Row(final long rowId, final long sentMs, final long receivedMs, @Nullable final String authorTail,
            @Nullable final String words)
        {
            this(rowId, sentMs, receivedMs, authorTail, null, null, false, false, null);
            this.words = words;
            this.wordsRead = true;
        }

        private Row(final long rowId, final long sentMs, final long receivedMs, @Nullable final String authorTail,
                    @Nullable final String storedText, @Nullable final Supplier<String> captionText,
                    final boolean groupText, final boolean textEdited, @Nullable final BooleanSupplier captionEdited)
        {
            this.rowId = rowId;
            this.sentMs = sentMs;
            this.receivedMs = receivedMs;
            this.authorTail = authorTail == null ? "" : authorTail.toUpperCase(java.util.Locale.ROOT);
            this.storedText = storedText;
            this.captionText = captionText;
            this.groupText = groupText;
            this.textEdited = textEdited;
            this.captionEdited = captionEdited;
        }

        /** The words a quote of it carries, as the clients quote them (without a reply's header and mentions). */
        @Nullable
        String words()
        {
            if (!wordsRead)
            {
                final String stored = (captionText == null) ? storedText : captionText.get();
                words = stored == null ? null
                                       : groupText ? GroupMentionHelper.parse(stored).bodyText
                                                   : MessageReplyHelper.parse(stored).bodyText;
                wordsRead = true;
            }
            return words;
        }

        long distanceTo(final long timeMs)
        {
            return distance(sentMs, receivedMs, timeMs);
        }

        /**
         * KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6): the words it says were edited since it came: a text's
         * own, a photo's or a video's those of its caption.
         */
        boolean wordsEdited()
        {
            if (captionText != null)
            {
                return (captionEdited != null) && captionEdited.getAsBoolean();
            }
            return textEdited;
        }
    }

    private ReplyTargetMatcher()
    {
    }

    /**
     * A message of the chat with one person. Its author is the person when it came in and us when we sent it;
     * {@code ownTail} is our own key's tail ("" while it is not known). {@code caption} gives the text as stored that a
     * file shows as its caption, or null.
     */
    static Row directRow(final Message message, @Nullable final String ownTail, final Supplier<String> caption)
    {
        return directRow(message, ownTail, caption, null);
    }

    /** KHANDAQ (B1): and {@code captionEdited} tells whether that caption was edited. */
    static Row directRow(final Message message, @Nullable final String ownTail, final Supplier<String> caption,
                         @Nullable final BooleanSupplier captionEdited)
    {
        final String author = message.direction == 0 ? MessageReplyHelper.pubkeyTail(message.tox_friendpubkey)
                                                     : (ownTail == null ? "" : ownTail);
        final boolean file = message.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value;
        final String text = file ? null : (message.text == null ? "" : message.text);
        return new Row(message.id, message.sent_timestamp, message.rcvd_timestamp, author, text,
                       file ? caption : null, false, !file && message.edited, file ? captionEdited : null);
    }

    /** A message of a group: its row carries its author's key in the group, ours on what we sent. */
    static Row groupRow(final GroupMessage message, final Supplier<String> caption)
    {
        return groupRow(message, caption, null);
    }

    /** KHANDAQ (B1): and {@code captionEdited} tells whether that caption was edited. */
    static Row groupRow(final GroupMessage message, final Supplier<String> caption,
                        @Nullable final BooleanSupplier captionEdited)
    {
        final boolean file = message.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value;
        final boolean noWords = file || TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(message.tox_group_peer_pubkey);
        final String text = noWords ? null : (message.text == null ? "" : message.text);
        return new Row(message.id, message.sent_timestamp, message.rcvd_timestamp,
                       MessageReplyHelper.pubkeyTail(message.tox_group_peer_pubkey), text, file ? caption : null, true,
                       !noWords && message.edited, file ? captionEdited : null);
    }

    /**
     * KHANDAQ (B1): what {@code from} gives, asked of it once, the first time: a caption looked up for its words and for
     * its edit.
     */
    static <T> Supplier<T> once(final Supplier<T> from)
    {
        return new Supplier<T>()
        {
            private boolean asked;
            @Nullable
            private T value;

            @Override
            public T get()
            {
                if (!asked)
                {
                    value = from.get();
                    asked = true;
                }
                return value;
            }
        };
    }

    /** The index in {@code rows} of the message the quote names, or -1 when the chat holds none. */
    static int find(@Nullable final List<Row> rows, @Nullable final MessageReplyHelper.ReplyMeta meta)
    {
        if ((rows == null) || (meta == null))
        {
            return -1;
        }
        final boolean hasTime = meta.sortTimestampMs > 0L;
        final String tail = meta.senderPubkeyTail == null ? ""
                                                          : meta.senderPubkeyTail.trim().toUpperCase(
                                                                  java.util.Locale.ROOT);
        final Quote quote = Quote.of(meta.previewText);
        int best = -1;
        int bestRank = -1;
        long bestDistance = Long.MAX_VALUE;
        for (int i = 0; i < rows.size(); i++)
        {
            final Row row = rows.get(i);
            if (row == null)
            {
                continue;
            }
            final long distance = hasTime ? row.distanceTo(meta.sortTimestampMs) : Long.MAX_VALUE;
            // On the replier's phone the header's row id is the message's own, when the time agrees (KHANDAQ #197:
            // a row id from another device, or from before the database was made anew, names another message).
            if ((meta.localMessageId > 0L) && (row.rowId == meta.localMessageId)
                    && (!hasTime || (distance <= SAME_TIME_MS)))
            {
                return i;
            }
            if (!hasTime || (distance > SAME_WORDS_MS))
            {
                continue;
            }
            final boolean sameWords = quote.saidBy(row.words());
            if (!sameWords && (distance > SAME_TIME_MS))
            {
                continue;
            }
            final int author = tail.isEmpty() ? 1 : (tail.equals(row.authorTail) ? 2 : 0);
            final int rank = (sameWords ? 4 : 0) + author;
            if ((rank > bestRank) || ((rank == bestRank) && (distance < bestDistance)))
            {
                best = i;
                bestRank = rank;
                bestDistance = distance;
            }
        }
        return best;
    }

    /** How far a message is dated here from {@code timeMs}: by its sending or its arrival, the nearer. */
    static long distance(final long sentMs, final long receivedMs, final long timeMs)
    {
        long nearest = Long.MAX_VALUE;
        if (sentMs > 0L)
        {
            nearest = Math.abs(sentMs - timeMs);
        }
        if (receivedMs > 0L)
        {
            nearest = Math.min(nearest, Math.abs(receivedMs - timeMs));
        }
        return nearest;
    }

    /** True when a message with these {@code words} says what {@code quoted} quotes. */
    static boolean sameWords(@Nullable final String quoted, @Nullable final String words)
    {
        return Quote.of(quoted).saidBy(words);
    }

    /**
     * The words on one line as every client quotes them: the reply markers out, control characters out, each run of
     * white space one space (a line break is a space in a quote).
     */
    static String oneLine(@Nullable final String text)
    {
        if ((text == null) || text.isEmpty())
        {
            return "";
        }
        final String cleaned = text.replace(MessageReplyHelper.FOOTER, "").replace(MessageReplyHelper.HEADER_PREFIX,
                                                                                    "");
        final StringBuilder out = new StringBuilder(cleaned.length());
        boolean space = false;
        for (int i = 0; i < cleaned.length(); i++)
        {
            final char c = cleaned.charAt(i);
            if (Character.isWhitespace(c) || Character.isSpaceChar(c))
            {
                space = out.length() > 0;
                continue;
            }
            if (Character.isISOControl(c))
            {
                continue;
            }
            if (space)
            {
                out.append(' ');
                space = false;
            }
            out.append(c);
        }
        return out.toString();
    }

    /** The quoted words of a reply, ready to compare. */
    private static final class Quote
    {
        /** The words as the quote has them, its ellipsis kept; "" when the quote has none. */
        final String whole;
        /** The words before the ellipsis of a quote cut short, null when the quote is not cut. */
        @Nullable
        final String start;

        private Quote(final String whole, @Nullable final String start)
        {
            this.whole = whole;
            this.start = start;
        }

        static Quote of(@Nullable final String quoted)
        {
            final String whole = oneLine(quoted);
            final boolean cut = (whole.length() > SHORTEST_CUT_QUOTE) && (whole.charAt(whole.length() - 1) == ELLIPSIS);
            return new Quote(whole, cut ? whole.substring(0, whole.length() - 1).trim() : null);
        }

        boolean saidBy(@Nullable final String words)
        {
            if ((words == null) || whole.isEmpty())
            {
                return false;
            }
            final String said = oneLine(words);
            return said.equals(whole) || ((start != null) && !start.isEmpty() && said.startsWith(start));
        }
    }
}
