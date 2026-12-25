package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.annotation.Nullable;

import org.khandaq.messenger.R;

import java.util.Collection;
import java.util.Collections;

/** Encode/decode Telegram-style reply metadata embedded in plain message text. */
final class MessageReplyHelper
{
    static final String HEADER_PREFIX = "[KQ|";
    static final String HEADER_SUFFIX = "]";
    static final String FOOTER = "[KQ/end]";
    /** The mention block of older iOS builds; like the current one, it is not unknown markup. */
    private static final String LEGACY_MENTION_PREFIX = "[KQ|m]";

    static final class ReplyMeta
    {
        long localMessageId;
        /** Last 8 chars of sender pubkey (uppercase), may be empty for legacy DM. */
        String senderPubkeyTail;
        long sortTimestampMs;
        String senderName;
        String previewText;
        /** Legacy swipe-quote without structured metadata. */
        boolean legacyQuote;
        /**
         * KHANDAQ (0.2.58, as iOS 0.2.56): how the bar above the field names the author when the header
         * names them otherwise: "You" over a reply to your own message, whose header names you as the
         * others know you. It never goes on the wire ({@link #encode} writes senderName); null for a reply
         * that arrived.
         */
        @Nullable
        String localSenderName;
        /**
         * KHANDAQ (inbox #10, 27.11): the message this reply quotes was deleted here, so the quote says so instead of
         * its words. It never goes on the wire; set where the reply is shown (HelperReply.markDeletedTarget).
         */
        boolean targetDeleted;
        /**
         * KHANDAQ (01.12.2026, #102): whose message the quote is, as far as this device knows: ours, or of the person or
         * the member with this key, whose tone their name has; neither for an author unknown here. Never on the wire;
         * set where the reply is shown (HelperReply.nameQuotedAuthor).
         */
        boolean authorIsSelf;
        @Nullable
        String authorKey;
        /** KHANDAQ (inbox #115): the header names nobody, and no author confirmed here is known for what it quotes. */
        boolean authorUnconfirmed;
        /**
         * KHANDAQ (inbox #115): the name over the quote, when it is one, as this device shows its author; "" for none,
         * null while nobody has asked (shownAuthor). senderName is what the header carries.
         */
        @Nullable
        String shownName;
        /**
         * KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6): what the quote says in place of previewText: the
         * words now of the message it quotes, edited since; null for the words it carries. Never on the wire; set where
         * the reply is shown (HelperReply.markDeletedTarget, ReplyHeads.sayWordsNow).
         */
        @Nullable
        String wordsNow;
        /** KHANDAQ (B1): the picture whose caption it quotes was saved empty: its label in place of the words. */
        @Nullable
        ReplyHeads.Picture pictureNow;
        /**
         * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 53): the topic of the message of the group it answers,
         * which the reply goes into with the block of that topic (ForumTopicPlace.sendsInto); null for General and for
         * a reply to a person. Never on the wire as itself: the block of each part says it. The draft keeps it.
         */
        @Nullable
        String forumTopic;
    }

    /**
     * KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6): the words the quote of a reply shows before they are
     * written for the screen (quoteForDisplay): those of the message now, the label of a picture whose caption was
     * saved empty, or those it carries.
     */
    static String shownWords(final Context context, final ReplyMeta reply)
    {
        if (reply.wordsNow != null)
        {
            return reply.wordsNow;
        }
        return (reply.pictureNow != null) ? reply.pictureNow.label(context) : reply.previewText;
    }

    static final class ParsedMessage
    {
        @Nullable
        public ReplyMeta reply;
        public String bodyText;
    }

    private MessageReplyHelper()
    {
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rules 4 and 5): a text of a topic opens with its block, which
     * nothing shows, copies, quotes or searches: the rest is read as a text without one is read. A block with nothing
     * after it says so in words, as markup with nothing after it does. A block is read so in any chat; only a file's id
     * names a topic in a group alone (ForumTopicRules.fileTopic).
     */
    static ParsedMessage parse(final String rawText)
    {
        final ForumTopicRules.Block block = ForumTopicRules.readBlock(rawText);
        if (block.topic == null)
        {
            return parseAfterBlock(rawText);
        }
        if (block.rest.isEmpty())
        {
            final ParsedMessage parsed = new ParsedMessage();
            parsed.bodyText = unknownFormatSentence();
            return parsed;
        }
        return parseAfterBlock(block.rest);
    }

    /**
     * A text as {@link #parse} reads it once its block is gone: the head of a reply, a legacy quote, else its readable
     * body. A whole text is read here as every build before topics reads it (tools/topics/topic_vectors.json, oldView).
     */
    static ParsedMessage parseAfterBlock(final String rawText)
    {
        final ParsedMessage parsed = new ParsedMessage();
        if (rawText == null || rawText.isEmpty())
        {
            parsed.bodyText = "";
            return parsed;
        }

        if (rawText.startsWith(HEADER_PREFIX))
        {
            final int headerEnd = rawText.indexOf(HEADER_SUFFIX);
            final ReplyMeta meta = headerEnd > 0
                    ? parseHeader(rawText.substring(HEADER_PREFIX.length(), headerEnd)) : null;
            if (meta != null)
            {
                final int previewStart = headerEnd + HEADER_SUFFIX.length();
                final int footerStart = rawText.indexOf(FOOTER);
                if (footerStart >= previewStart)
                {
                    // The normal form: the preview stands between the header and the [KQ/end] footer, the
                    // body follows the footer.
                    if (previewStart < footerStart)
                    {
                        meta.previewText = rawText.substring(previewStart, footerStart).trim();
                    }
                    parsed.bodyText = bodyStart(rawText, footerStart + FOOTER.length());
                }
                else
                {
                    // KHANDAQ (#146, as iOS): the footer is missing (a peer build that leaves it out, or a
                    // message cut short). parseHeader has read the message ID and the time as numbers, so
                    // this is a reply, and its marker is not shown as the body: the first line after the
                    // header is the quoted preview, the rest is the body.
                    int start = previewStart;
                    while (start < rawText.length() && isLineBreak(rawText.charAt(start)))
                    {
                        start++;
                    }
                    int lineEnd = start;
                    while (lineEnd < rawText.length() && !isLineBreak(rawText.charAt(lineEnd)))
                    {
                        lineEnd++;
                    }
                    meta.previewText = rawText.substring(start, lineEnd).trim();
                    parsed.bodyText = bodyStart(rawText, lineEnd + 1);
                }
                parsed.reply = meta;
                return parsed;
            }
        }

        if (rawText.startsWith(TRIFAGlobals.TEXT_QUOTE_STRING_1))
        {
            final int end = rawText.indexOf(TRIFAGlobals.TEXT_QUOTE_STRING_2);
            if (end > 0)
            {
                final ReplyMeta meta = new ReplyMeta();
                meta.legacyQuote = true;
                meta.previewText = rawText.substring(TRIFAGlobals.TEXT_QUOTE_STRING_1.length(), end).trim();
                parsed.reply = meta;
                int bodyStart = end + TRIFAGlobals.TEXT_QUOTE_STRING_2.length();
                while (bodyStart < rawText.length() && rawText.charAt(bodyStart) == '\n')
                {
                    bodyStart++;
                }
                parsed.bodyText = rawText.substring(bodyStart);
                return parsed;
            }
        }

        parsed.bodyText = readableBody(rawText);
        return parsed;
    }

    /**
     * Khandaq markup this build cannot read (a newer reply form, a block another client added) is not
     * shown as a service string (redesign stage 3, item 10; design/DESIGN.md, "Unknown markup, on every
     * client"). A message that opens with it keeps the text after the markup; one that is nothing but
     * markup says so in words. The rows, the chat list and the notifications all read the body here.
     */
    static String readableBody(final String rawText)
    {
        final String body = textAfterUnknownMarkup(rawText);
        if (body == null)
        {
            return rawText;
        }
        return body.isEmpty() ? unknownFormatSentence() : body;
    }

    /**
     * The text after markup this build cannot read, taken as iOS takes it: after the [KQ/end] footer when
     * there is one, otherwise after the first "]". Empty when nothing follows the markup; null when the
     * text does not open with such markup. Mention blocks are not unknown: the group parser reads them.
     */
    @Nullable
    static String textAfterUnknownMarkup(@Nullable final String rawText)
    {
        if (rawText == null || !rawText.startsWith(HEADER_PREFIX)
            || rawText.startsWith(GroupMentionHelper.MENTION_BLOCK_PREFIX)
            || rawText.startsWith(LEGACY_MENTION_PREFIX))
        {
            return null;
        }
        final int footerStart = rawText.indexOf(FOOTER);
        final int headerEnd = rawText.indexOf(HEADER_SUFFIX);
        final String rest;
        if (footerStart >= 0)
        {
            rest = rawText.substring(footerStart + FOOTER.length());
        }
        else if (headerEnd >= 0)
        {
            rest = rawText.substring(headerEnd + HEADER_SUFFIX.length());
        }
        else
        {
            rest = "";
        }
        return withoutControlCharacters(rest).trim();
    }

    /** The sentence for a message that is nothing but markup this build cannot read, in the app's language. */
    private static String unknownFormatSentence()
    {
        final Context context = MainActivity.context_s;
        return context == null ? "" : context.getString(R.string.air_message_unknown_format);
    }

    /** Control characters out, line breaks kept, as iOS cleans a body before showing it. */
    private static String withoutControlCharacters(final String value)
    {
        final StringBuilder kept = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++)
        {
            final char c = value.charAt(i);
            if (!Character.isISOControl(c) || c == '\n' || c == '\r')
            {
                kept.append(c);
            }
        }
        return kept.toString();
    }

    static String encode(final ReplyMeta meta, final String bodyText)
    {
        if (meta == null)
        {
            return bodyText == null ? "" : bodyText;
        }

        // KHANDAQ (task 27, docs/DESIGN-emoji.md): the quoted words travel without the removed emoji.
        final String preview = truncatePreview(KhandaqEmojiRules.typed(meta.previewText == null ? "" : meta.previewText));
        final String safeName = sanitizeField(meta.senderName);
        final String tail = meta.senderPubkeyTail == null ? "" : meta.senderPubkeyTail.toUpperCase();
        final String header = HEADER_PREFIX + meta.localMessageId + "|" + tail + "|" + meta.sortTimestampMs + "|"
                + safeName + HEADER_SUFFIX + "\n" + preview + "\n" + FOOTER + "\n";
        return header + (bodyText == null ? "" : bodyText);
    }

    static String previewForDisplay(final Context context, final String text, final int maxLen)
    {
        // Plain Java rather than TextUtils: encode() comes through here, and the JVM tests read the wire it writes.
        final String single = (text == null || text.isEmpty()) ? "" : text.replace('\n', ' ').replace('\r', ' ').trim();
        if (single.length() <= maxLen)
        {
            return single;
        }
        return single.substring(0, Math.max(0, maxLen - 1)).trim() + "…";
    }

    /**
     * KHANDAQ (owner, 28.11): the quoted words as the screen shows them (the quote over a reply, the bar over the field,
     * TalkBack): a quoted place is named with its coordinates (HelperLocationMessage.quoteText), not its wire text
     * "khandaq-location:…". Only the screen: encode() keeps the wire text, so each reader names it in its language.
     * KHANDAQ (inbox #84): iOS and the desktop up to 0.2.93 quote a voice note by the name of its file
     * ("voice_E4954286.file.m4a"); it reads "Voice message", as a reply from here quotes one.
     */
    static String quoteForDisplay(final Context context, final String text, final int maxLen)
    {
        if (context != null && isVoiceNoteName(text))
        {
            return previewForDisplay(context, context.getString(R.string.voice_message_label), maxLen);
        }
        // KHANDAQ (task 27, docs/DESIGN-emoji.md): the words as drawn, without the emoji the rules hide.
        final String drawn = context == null ? KhandaqEmojiShown.drawn(text) : KhandaqEmojiShown.line(context, text);
        return HelperLocationMessage.quoteText(context, previewForDisplay(context, drawn, maxLen));
    }

    /**
     * KHANDAQ (inbox #84): the words are the name of a voice note's file (PushPreviewPayload.fileKind), one word as
     * every client names one; words that only end like one are not.
     */
    static boolean isVoiceNoteName(@Nullable final String text)
    {
        final String name = text == null ? "" : text.trim();
        if (name.length() <= ".file.m4a".length())
        {
            return false;
        }
        for (int i = 0; i < name.length(); i++)
        {
            if (Character.isWhitespace(name.charAt(i)))
            {
                return false;
            }
        }
        return PushPreviewPayload.KIND_VOICE.equals(PushPreviewPayload.fileKind(name, null));
    }

    /** KHANDAQ (inbox #115, docs/NAMES.md §9): what the line over a quote says of its author (ReplyHeads). */
    static String shownAuthor(final Context context, final ReplyMeta reply)
    {
        if (reply.authorIsSelf)
        {
            return context.getString(R.string.chat_reply_self_name);
        }
        if (reply.authorUnconfirmed)
        {
            return context.getString(R.string.air_group_author_unconfirmed);
        }
        final String name = shownName(reply);
        return name.isEmpty() ? context.getString(R.string.chat_reply_unknown_sender) : name;
    }

    /** The name over a quote, "" when it says no name (shownAuthor); before anybody asked whose it is, the header's. */
    static String shownName(final ReplyMeta reply)
    {
        if (reply.authorIsSelf || reply.authorUnconfirmed)
        {
            return "";
        }
        return (reply.shownName != null) ? reply.shownName : ReplyHeads.carried(reply.senderName);
    }

    /**
     * KHANDAQ (inbox #115): the end of the key of the author a head names; "" when it names nobody by a key, and next
     * to a word that an older version wrote in place of a name: it may be of an author nobody confirmed, and only finds
     * the message (ReplyTargetMatcher).
     */
    static String authorTail(final ReplyMeta reply)
    {
        return (reply.legacyQuote || (reply.senderPubkeyTail == null) || ReplyHeads.isUnknownWord(reply.senderName))
               ? "" : reply.senderPubkeyTail.trim();
    }

    /**
     * The time in the head a text opens with, without the rest of the head; 0 for a text that opens with none. KHANDAQ
     * (GRP-16): a text of a topic opens with it after its block.
     */
    static long headTimeMs(@Nullable final String raw)
    {
        final String rawText = ForumTopicRules.withoutBlock(raw);
        if ((rawText == null) || !rawText.startsWith(HEADER_PREFIX))
        {
            return 0L;
        }
        final int tail = rawText.indexOf('|', HEADER_PREFIX.length());
        final int time = (tail < 0) ? -1 : rawText.indexOf('|', tail + 1);
        final int name = (time < 0) ? -1 : rawText.indexOf('|', time + 1);
        if (name < 0)
        {
            return 0L;
        }
        try
        {
            return Long.parseLong(rawText.substring(time + 1, name).trim());
        }
        catch (NumberFormatException ignored)
        {
            // Markup of another kind.
            return 0L;
        }
    }

    /**
     * KHANDAQ (inbox #46): our own Tox public key (the first 64 hex digits of our Tox ID), "" before it is known. A
     * reply to our own message names us by it as its author, as iOS and the desktop do.
     */
    static String ownPublicKey()
    {
        final String toxId = TRIFAGlobals.global_my_toxid;
        final int length = ToxVars.TOX_PUBLIC_KEY_SIZE * 2;
        return (toxId != null) && (toxId.length() >= length) ? toxId.substring(0, length) : "";
    }

    static String pubkeyTail(@Nullable final String pubkey)
    {
        if (pubkey == null || pubkey.length() < 8)
        {
            return pubkey == null ? "" : pubkey.toUpperCase();
        }
        return pubkey.substring(pubkey.length() - 8).toUpperCase();
    }

    /**
     * KHANDAQ (power, task 10, P1): whether a text is a reply to a message written with the given key (our key in a
     * group): its header names the author by the last 8 characters of the key. A legacy quote names nobody.
     */
    static boolean repliesTo(@Nullable final String rawText, @Nullable final String pubkey)
    {
        return (pubkey != null) && repliesToOneOf(rawText, Collections.singletonList(pubkey));
    }

    /**
     * KHANDAQ (parity GRP-15): whether a text is a reply to a message written with one of the given keys (our keys in a
     * group: the one we have now and those we had there before a rejoin), as {@link #repliesTo} asks of one key.
     */
    static boolean repliesToOneOf(@Nullable final String rawText, @Nullable final Collection<String> pubkeys)
    {
        if (rawText == null || pubkeys == null || pubkeys.isEmpty())
        {
            return false;
        }
        final ReplyMeta reply = parse(rawText).reply;
        final String tail = (reply == null) ? "" : authorTail(reply);
        if (tail.isEmpty())
        {
            return false;
        }
        for (final String pubkey : pubkeys)
        {
            if (pubkey != null && tail.equalsIgnoreCase(pubkeyTail(pubkey.trim())))
            {
                return true;
            }
        }
        return false;
    }

    @Nullable
    private static ReplyMeta parseHeader(final String headerBody)
    {
        try
        {
            final String[] parts = headerBody.split("\\|", 4);
            if (parts.length < 4)
            {
                return null;
            }
            final ReplyMeta meta = new ReplyMeta();
            meta.localMessageId = Long.parseLong(parts[0].trim());
            meta.senderPubkeyTail = parts[1].trim();
            meta.sortTimestampMs = Long.parseLong(parts[2].trim());
            meta.senderName = parts[3].trim();
            return meta;
        }
        catch (Exception ignored)
        {
            return null;
        }
    }

    private static String truncatePreview(final String text)
    {
        // KHANDAQ (audit #18): strip the footer/header sentinels so a quoted message whose body literally
        // contains "[KQ/end]" can't make parse() split the preview at the wrong offset (garbled render).
        final String cleaned = text == null ? "" : text.replace(FOOTER, "").replace(HEADER_PREFIX, "");
        return previewForDisplay(null, cleaned, 200);
    }

    private static String sanitizeField(final String value)
    {
        if (value == null)
        {
            return "";
        }
        // KHANDAQ (audit #18): also strip the reply sentinels so a sender name containing ']' (HEADER_SUFFIX)
        // or a '[KQ..' token can't truncate the header early on parse (indexOf(']')) or forge a quote.
        return value.replace(FOOTER, "").replace(HEADER_PREFIX, "").replace(HEADER_SUFFIX, "")
                .replace('|', ' ').replace('\n', ' ').replace('\r', ' ').trim();
    }

    /** The body from index start on, without the white space it opens with; empty past the end. */
    private static String bodyStart(final String rawText, final int start)
    {
        return start < rawText.length() ? trimLeading(rawText.substring(start)) : "";
    }

    private static boolean isLineBreak(final char c)
    {
        return c == '\n' || c == '\r';
    }

    private static String trimLeading(final String value)
    {
        if (value == null || value.isEmpty())
        {
            return "";
        }
        int start = 0;
        while (start < value.length() && Character.isWhitespace(value.charAt(start)))
        {
            start++;
        }
        return value.substring(start);
    }
}
