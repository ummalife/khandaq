package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.annotation.Nullable;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, Notifications): the line of a forwarded file alerts once with
 * its file, as an album's caption does (MediaAlbumAlerts). Every message notification of no album passes here
 * (HelperMsgNotification.change_msg_notification): of a file that says a line follows (the forward tag of a file, a
 * circle forwarded) and its line, joined by the rule of the line (ForwardLine: its tag to a person, in a group the
 * first text of the file's author 0 to 5 s after it that opens with header lines), the first to come alerts and both
 * carry the mark of their pair (PushPreviewSeen.forwardLineMark). The second therefore only brings the chat's
 * notification up to date, silently: the file's words, "Forwarded from" and the name, and the words of the line under
 * them.
 */
final class ForwardLineAlerts
{
    /** How long a file and its line are remembered after the last of the two came. */
    static final long FORGET_MS = 30L * 60L * 1000L;

    private static final Gate GATE = new Gate();

    /** How the notification says the line: "Forwarded from" and the name, in the app's language. */
    interface Words
    {
        String forwarded(AirForward.Line line);
    }

    /** The words of English, as the cases of tools/forwards write them. */
    static final Words ENGLISH = line -> {
        final String group = (line.group == null) ? "" : AirForward.DOT + line.group;
        return line.name.isEmpty() ? "Forwarded" + group : "Forwarded from " + line.name + group;
    };

    /** What the notification of a row of a pair says, and its event with the mark of the pair. */
    static final class Shown
    {
        final String text;
        final PushPreviewSeen.Event event;

        Shown(final String text, final PushPreviewSeen.Event event)
        {
            this.text = text;
            this.event = event;
        }
    }

    /** What the gate says of a row of a pair: its pair, whether it alerts, and what the second folds. */
    static final class Verdict
    {
        /** The pair, as PushPreviewSeen.forwardLineMark takes it. */
        final String pair;
        /** The row is the first of its pair to come: it alerts. */
        final boolean alerts;
        /** The words of the file's notification; null while the file has not come. */
        @Nullable
        final String fileWords;
        /** The text of the line as it came; null while the line has not come. */
        @Nullable
        final String lineText;

        Verdict(final String pair, final boolean alerts, @Nullable final String fileWords,
                @Nullable final String lineText)
        {
            this.pair = pair;
            this.alerts = alerts;
            this.fileWords = fileWords;
            this.lineText = lineText;
        }
    }

    /** The files and lines that came, apart from any screen. */
    static final class Gate
    {
        private static final class Pair
        {
            final String id;
            @Nullable
            String fileWords;
            @Nullable
            String lineText;
            long lastMs;

            Pair(final String id)
            {
                this.id = id;
            }
        }

        private static final class Waiting
        {
            final String pair;
            final String fileIdHex;
            final String fileWords;
            final long ms;

            Waiting(final String pair, final String fileIdHex, final String fileWords, final long ms)
            {
                this.pair = pair;
                this.fileIdHex = fileIdHex;
                this.fileWords = fileWords;
                this.ms = ms;
            }
        }

        /** A person's pairs, by chat, author and forward id. */
        private final Map<String, Pair> pairs = new LinkedHashMap<>();
        /** In a group: the file whose line is its author's next text within 5 s, by chat and author. */
        private final Map<String, Waiting> waiting = new LinkedHashMap<>();

        private void forget(final long nowMs)
        {
            final Iterator<Pair> it = pairs.values().iterator();
            while (it.hasNext())
            {
                final long apart = nowMs - it.next().lastMs;
                if ((apart < 0L) || (apart > FORGET_MS))
                {
                    it.remove();
                }
            }
            // A file waits for its line only 5 s (ForwardLine.isLineOfGroupFile); it is let go with the pairs.
            final Iterator<Waiting> files = waiting.values().iterator();
            while (files.hasNext())
            {
                final long apart = nowMs - files.next().ms;
                if ((apart < 0L) || (apart > FORGET_MS))
                {
                    files.remove();
                }
            }
        }

        private static String key(final String chat, final String author, final String id)
        {
            return lower(chat) + "|" + lower(author) + "|" + lower(id);
        }

        private Pair pair(final String chat, final String author, final String forwardId)
        {
            final String key = key(chat, author, forwardId);
            Pair pair = pairs.get(key);
            if (pair == null)
            {
                pair = new Pair(key);
                pairs.put(key, pair);
            }
            return pair;
        }

        /** A person's file that says a line follows, with the words of its notification, by its forward id. */
        synchronized Verdict personFile(final String chat, final String author, final String forwardId,
                                        final String words, final long nowMs)
        {
            forget(nowMs);
            final Pair pair = pair(chat, author, forwardId);
            final boolean first = (pair.fileWords == null) && (pair.lineText == null);
            if (pair.fileWords == null)
            {
                pair.fileWords = words;
            }
            pair.lastMs = nowMs;
            return new Verdict(pair.id, first, pair.fileWords, pair.lineText);
        }

        /** A person's text whose id is the forward tag of a line, by its forward id. */
        synchronized Verdict personLine(final String chat, final String author, final String forwardId,
                                        final String text, final long nowMs)
        {
            forget(nowMs);
            final Pair pair = pair(chat, author, forwardId);
            final boolean first = (pair.fileWords == null) && (pair.lineText == null);
            if (pair.lineText == null)
            {
                pair.lineText = text;
            }
            pair.lastMs = nowMs;
            return new Verdict(pair.id, first, pair.fileWords, pair.lineText);
        }

        /** A group's file that says a line follows, by its id: its author's next text within 5 s may be its line. */
        synchronized Verdict groupFile(final String chat, final String author, final String fileIdHex,
                                       final String words, final long nowMs)
        {
            forget(nowMs);
            final String pair = key(chat, author, fileIdHex);
            waiting.put(lower(chat) + "|" + lower(author), new Waiting(pair, fileIdHex, words, nowMs));
            return new Verdict(pair, true, words, null);
        }

        /**
         * A group's text of {@code author}: the line of their file when it is their first text, not {@code aside} (a
         * private message or a place, which are passed over), 0 to 5 s after the file, that opens with header lines;
         * null for any other.
         */
        @Nullable
        synchronized Verdict groupText(final String chat, final String author, final boolean aside,
                                       final String text, final long nowMs)
        {
            forget(nowMs);
            if (aside)
            {
                return null;
            }
            final Waiting file = waiting.remove(lower(chat) + "|" + lower(author));
            if ((file == null) || !ForwardLine.isLineOfGroupFile(file.fileIdHex, file.ms, nowMs, text))
            {
                return null;
            }
            return new Verdict(file.pair, false, file.fileWords, text);
        }

        synchronized void clear()
        {
            pairs.clear();
            waiting.clear();
        }
    }

    private ForwardLineAlerts()
    {
    }

    /**
     * The notification of a row of the chat {@code chatKey} (a person's key, or a group's id with the member's key
     * {@code groupPeerKey}): null when the row is of no pair, as far as its event tells. {@code text} is what the row
     * says as it came, {@code shown} what its notification says.
     */
    @Nullable
    static Shown of(@Nullable final Context context, final String chatKey, @Nullable final String groupPeerKey,
                    @Nullable final PushPreviewSeen.Event event, @Nullable final String text,
                    @Nullable final String shown)
    {
        final Words words = (context == null) ? ENGLISH : line -> AirTranscript.forwardLine(
                context, line, () -> (groupPeerKey == null) ? HelperFriend.contact_fallback_label(chatKey)
                                                            : HelperFriend.member_fallback_label(groupPeerKey));
        return of(GATE, words, chatKey, groupPeerKey, event, text, shown, System.currentTimeMillis());
    }

    @Nullable
    static Shown of(final Gate gate, final Words words, final String chatKey, @Nullable final String groupPeerKey,
                    @Nullable final PushPreviewSeen.Event event, @Nullable final String text,
                    @Nullable final String shown, final long nowMs)
    {
        if ((event == null) || (chatKey == null) || event.reaction)
        {
            return null;
        }
        final boolean group = (groupPeerKey != null) && !groupPeerKey.isEmpty();
        final String author = group ? groupPeerKey : chatKey;
        final String came = (text == null) ? "" : text;
        final String says = (shown == null) ? came : shown;
        final Verdict verdict;
        if (event.where == MediaAlbum.Where.FILE)
        {
            final ForwardLine.Tag tag = ForwardLine.read(event.wireId);
            if (!saysALineFollows(tag))
            {
                return null;
            }
            verdict = group ? gate.groupFile(chatKey, author, event.wireId, says, nowMs)
                            : gate.personFile(chatKey, author, tag.forwardId, says, nowMs);
        }
        else if (!group && (event.where == MediaAlbum.Where.TEXT))
        {
            final ForwardLine.Tag tag = ForwardLine.read(event.wireId);
            if (!tag.kind.equals("forward") || (tag.index != ForwardLine.LINE))
            {
                return null;
            }
            verdict = gate.personLine(chatKey, author, tag.forwardId, came, nowMs);
        }
        else if (group && event.groupText)
        {
            verdict = gate.groupText(chatKey, author, HelperLocationMessage.parse(came) != null, came, nowMs);
        }
        else
        {
            return null;
        }
        if (verdict == null)
        {
            return null;
        }
        final PushPreviewSeen.Event marked = PushPreviewSeen.withMark(event,
                                                                      PushPreviewSeen.forwardLineMark(verdict.pair));
        if (verdict.alerts || (verdict.fileWords == null) || (verdict.lineText == null))
        {
            return new Shown(says, marked);
        }
        return new Shown(folded(verdict.fileWords, verdict.lineText, words), marked);
    }

    /**
     * What a file whose line came says: its words, then "Forwarded from" and the name as the line over the file says
     * them, then the words after the header (a picture's caption), each on a line of its own.
     */
    static String folded(final String fileWords, final String lineText, final Words words)
    {
        final AirForward.Shown line = AirForward.showLine(AirForward.Where.PERSON, false, true, lineText, () -> null);
        if (line.line == null)
        {
            return fileWords;
        }
        final String after = line.words.trim();
        return fileWords + "\n" + words.forwarded(line.line) + (after.isEmpty() ? "" : "\n" + after);
    }

    /**
     * A file whose line the notifications fold: the forward tag of a file, or a circle forwarded. An album's line is
     * its caption, which MediaAlbumAlerts folds.
     */
    static boolean saysALineFollows(final ForwardLine.Tag tag)
    {
        return (tag.kind.equals("forward") && (tag.index == ForwardLine.FILE))
               || (tag.kind.equals("circle") && tag.forwarded && (tag.forwardId != null));
    }

    private static String lower(@Nullable final String s)
    {
        return (s == null) ? "" : s.toLowerCase(Locale.ROOT);
    }
}
