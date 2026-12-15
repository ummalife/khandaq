package com.zoffcc.applications.trifa;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (01.12.2026, #102; 02.12.2026, inbox #113): a forwarded message (design/DESIGN.md, "Replies, forwards,
 * reactions" and "Forward"; the cases the clients share are tools/forwards/forward_vectors.json): its bubble says where
 * it came from on a line of its own and shows the words after it.
 *
 * <p>The text travels, and is kept, copied and searched, with its header line in front: {@link #MARK} and the name as
 * Android writes it ("Amina", or "Amina", a middle dot and the group), or the mark and "Forwarded from Amina" in the
 * writer's language, as iOS and the desktop do. A forward writes one header; a text kept by an older version can have
 * one for each time it was forwarded, and is shown by the outer one. Pure Java, no Android runtime.
 */
final class AirForward
{
    /** Opens a header line; it travels, and every client looks for it (iOS MessageReplyHelper.forwardMark). */
    static final String MARK = "↪ ";
    /** Between a member and the group in Android's header (FavoritesChatHelper). */
    static final String DOT = " · ";
    /** A line longer than this is words, not a header: no name and no group are as long. */
    static final int HEADER_MAX_CHARS = 512;
    /** A text shows at most this many header lines as such; what follows them stays words. */
    static final int MAX_HEADERS = 3;

    /** "Forwarded from " as iOS and the desktop write it before the name: English, Russian, Arabic (both), Chinese. */
    private static final String[] FROM = {
            "Forwarded from ",
            "Переслано от ",
            "معاد توجيهها من ",
            "أُعيد توجيهها من ",
            "转发自",
    };
    /**
     * A line that names nobody, as the clients write it in the same languages (Arabic in both forms: iOS writes the
     * first, the desktop the second), alone or before the dot and the group.
     */
    private static final String[] NOBODY = {
            "Forwarded",
            "Переслано",
            "معاد توجيهها",
            "أُعيد توجيهها",
            "已转发",
    };
    /** The app's own words for a person without a name, "Member #A1B2C3" (docs/NAMES.md 5.2): not cleaned as a name. */
    private static final Pattern LABEL = Pattern.compile(".+ #[0-9A-F]{6}");

    /** Whom a header line names: the person, "" for nobody, and the group, null for none; both cleaned. */
    static final class Said
    {
        final String name;
        @Nullable
        final String group;

        Said(final String name, @Nullable final String group)
        {
            this.name = name;
            this.group = group;
        }
    }

    /** Whom the message came from, the outer line first. */
    final List<Said> said;
    /** The words without the header. */
    final String words;

    private AirForward(final List<Said> said, final String words)
    {
        this.said = Collections.unmodifiableList(said);
        this.words = words;
    }

    /** The forwarded message {@code text} is; null for any other, and for a header with no words after it. */
    @Nullable
    static AirForward of(@Nullable final String text)
    {
        if (text == null)
        {
            return null;
        }
        List<Said> said = null;
        int at = 0;
        while (said == null || said.size() < MAX_HEADERS)
        {
            final int start = afterMark(text, at);
            final int end = start < 0 ? -1 : text.indexOf('\n', start);
            final String label = end < 0 || end - start > HEADER_MAX_CHARS ? "" : text.substring(start, end).trim();
            if (label.isEmpty())
            {
                break;
            }
            if (said == null)
            {
                said = new ArrayList<>(1);
            }
            said.add(saidIn(label));
            at = end + 1;
        }
        return said == null || isBlank(text, at) ? null : new AirForward(said, text.substring(at));
    }

    /**
     * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): the line of a forwarded file {@code text} is:
     * its header lines and the words after them, which may be none, the last header line ending where the text does
     * too; null for a text that opens with no header line.
     */
    @Nullable
    static AirForward ofLine(@Nullable final String text)
    {
        final AirForward forward = of(text);
        if ((forward != null) || (text == null))
        {
            return forward;
        }
        List<Said> said = null;
        int at = 0;
        while (said == null || said.size() < MAX_HEADERS)
        {
            final int start = afterMark(text, at);
            if (start < 0)
            {
                break;
            }
            final int newline = text.indexOf('\n', start);
            final int end = newline < 0 ? text.length() : newline;
            final String label = end - start > HEADER_MAX_CHARS ? "" : text.substring(start, end).trim();
            if (label.isEmpty())
            {
                break;
            }
            if (said == null)
            {
                said = new ArrayList<>(1);
            }
            said.add(saidIn(label));
            at = Math.min(end + 1, text.length());
        }
        return said == null || !isBlank(text, at) ? null : new AirForward(said, "");
    }

    /** What an entry shows of {@code text}: without the header of a forwarded message, any other text as it is. */
    @Nullable
    static String words(@Nullable final String text)
    {
        final AirForward forward = of(text);
        return forward == null ? text : forward.words;
    }

    // ---- how a chat shows it ----

    /** The chat a message stands in. */
    enum Where
    {
        SAVED, PERSON, GROUP
    }

    /** The author of a message, asked only when the line names them. */
    interface Author
    {
        /** The name they gave themselves, as this device knows them by their key; "" or null for none. */
        @Nullable
        String ownName();
    }

    /** The line over the words of a forwarded message. */
    static final class Line
    {
        enum Kind
        {
            /** Whom the header says: {@link #name} ("" for nobody) and {@link #group}. */
            SAID,
            /** The author of the message by the name they gave themselves, {@link #name}. */
            AUTHOR,
            /** The author of the message by the label of their key: a contact, or a member in a group. */
            AUTHOR_LABEL,
            /** Our word for whoever uses the device. */
            YOU
        }

        final Kind kind;
        final String name;
        @Nullable
        final String group;

        Line(final Kind kind, final String name, @Nullable final String group)
        {
            this.kind = kind;
            this.name = name;
            this.group = group;
        }
    }

    /** How a chat shows a text: on our side or theirs, the line over its words, null for none, and the words. */
    static final class Shown
    {
        final boolean ours;
        @Nullable
        final Line line;
        final String words;

        Shown(final boolean ours, @Nullable final Line line, final String words)
        {
            this.ours = ours;
            this.line = line;
            this.words = words;
        }
    }

    /**
     * How a chat shows {@code text} (tools/forwards, "reads"). Every row of Saved Messages is ours: one with a header is
     * of whom it names, on their side, and one whose header names us is ours, with no line. Elsewhere the side is the
     * message's; a header with the word an older client wrote for whoever used it, over a message of its own, names the
     * author of this message.
     *
     * @param ours      the message is ours (every row of Saved Messages is)
     * @param confirmed its author is confirmed (in a group, one whose authorship nobody confirmed is not); a header
     *                  that names somebody in words is shown as it says all the same
     * @param author    whose the message is, asked only for such a header
     */
    static Shown show(final Where where, final boolean ours, final boolean confirmed, @Nullable final String text,
                      final Author author)
    {
        final String all = text == null ? "" : text;
        return shown(where, ours, confirmed, all, of(all), author);
    }

    /**
     * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): as {@link #show}, for the line of a forwarded
     * file, which may have no words: the side of the file, the line over it and the words of its caption ("" for none).
     */
    static Shown showLine(final Where where, final boolean ours, final boolean confirmed, @Nullable final String text,
                          final Author author)
    {
        final String all = text == null ? "" : text;
        return shown(where, ours, confirmed, all, ofLine(all), author);
    }

    private static Shown shown(final Where where, final boolean ours, final boolean confirmed, final String all,
                               @Nullable final AirForward forward, final Author author)
    {
        if (forward == null)
        {
            return new Shown(ours, null, all);
        }
        final Said outer = forward.said.get(0);
        if (where == Where.SAVED)
        {
            return isSelf(outer.name) ? new Shown(true, null, forward.words)
                                      : new Shown(false, said(outer), forward.words);
        }
        if (!isSelf(outer.name))
        {
            return new Shown(ours, said(outer), forward.words);
        }
        if (ours)
        {
            return new Shown(true, new Line(Line.Kind.YOU, "", null), forward.words);
        }
        final String name = confirmed ? ReplyHeads.carried(author.ownName()) : "";
        return new Shown(false, name.isEmpty() ? new Line(Line.Kind.AUTHOR_LABEL, "", null)
                                               : new Line(Line.Kind.AUTHOR, name, null), forward.words);
    }

    private static Line said(final Said outer)
    {
        return new Line(Line.Kind.SAID, outer.name, outer.group);
    }

    // ---- what a forward writes ----

    /**
     * What a forward of a row sends (tools/forwards, "writes"): one header over its words, or none; null when the row
     * has no words. Every header the text had goes, but the one a forward of ours wrote, which goes on as it is.
     *
     * @param from        the chat the row is in
     * @param ours        the row is ours (every row of Saved Messages is)
     * @param ownName     the name its author gave themselves, as this device knows them by their key (ours: our own)
     * @param confirmed   the row is of an author confirmed (in a group, one whose authorship nobody confirmed is not)
     * @param authorLabel the label of the author's key, for an author with no name of their own ("Member #A1B2C3")
     * @param text        what the row says
     * @param toSaved     the forward goes into Saved Messages, where the header of a member's row names the group too
     * @param groupTitle  the title of the group of a row of a group
     * @param nobody      this device's word for a header that names nobody ("Forwarded")
     */
    @Nullable
    static String write(final Where from, final boolean ours, @Nullable final String ownName, final boolean confirmed,
                        final String authorLabel, @Nullable final String text, final boolean toSaved,
                        @Nullable final String groupTitle, final String nobody)
    {
        final String all = text == null ? "" : text;
        final AirForward forward = of(all);
        final String words = forward == null ? all : forward.words;
        if (isBlank(words, 0))
        {
            return null;
        }
        if (ours)
        {
            if (forward != null && !isSelf(forward.said.get(0).name))
            {
                // A forward of ours: this device wrote its line by the key of the author, and it goes on as it is.
                final Said outer = forward.said.get(0);
                return header(outer.name, toSaved ? outer.group : null, nobody) + words;
            }
            return toSaved ? words : header(ReplyHeads.carried(ownName), null, nobody) + words;
        }
        final String group = toSaved && from == Where.GROUP ? groupTitle : null;
        if (!confirmed)
        {
            return header("", group, nobody) + words;
        }
        final String name = ReplyHeads.carried(ownName);
        return header(name.isEmpty() ? authorLabel : name, group, nobody) + words;
    }

    /**
     * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): the line a forward of a file sends, the
     * header {@link #write} writes for a text of its row and then {@code words} (the caption of a picture or an album,
     * "" for none); {@code line} is the line the file has here, null for none. Null when nothing goes: a file of ours
     * into Saved Messages with no words.
     */
    @Nullable
    static String writeLine(final Where from, final boolean ours, @Nullable final String ownName,
                            final boolean confirmed, final String authorLabel, @Nullable final String line,
                            final String words, final boolean toSaved, @Nullable final String groupTitle,
                            final String nobody)
    {
        final AirForward forward = ofLine(line);
        final String head = (forward == null) ? "" : line.substring(0, line.length() - forward.words.length());
        final String text = (head.isEmpty() || head.endsWith("\n") ? head : head + "\n") + "\u2063";
        final String written = write(from, ours, ownName, confirmed, authorLabel, text, toSaved, groupTitle, nobody);
        if (written == null)
        {
            return null;
        }
        final String header = written.substring(0, written.length() - 1);
        if (isBlank(words, 0))
        {
            // The header alone, without the line break after its last line.
            return header.isEmpty() ? null : header.substring(0, header.length() - 1);
        }
        return header + words;
    }

    /** A header line as Android writes it: the mark, the name or the word for nobody, the dot and the group. */
    private static String header(final String name, @Nullable final String group, final String nobody)
    {
        final StringBuilder line = new StringBuilder(MARK).append(name.isEmpty() ? nobody : NameRules.isolate(name));
        if (group != null && !group.trim().isEmpty())
        {
            line.append(DOT).append(NameRules.isolate(group.trim())); // docs/NAMES.md §6.2
        }
        return line.append('\n').toString();
    }

    // ---- reading a header ----

    /** Where the words after the mark of a header line start, for the line at {@code at}; -1 for any other line. */
    private static int afterMark(final String text, final int at)
    {
        int from = at;
        while (from < text.length() && (text.charAt(from) == ' ' || text.charAt(from) == '\t'))
        {
            from++;
        }
        return text.startsWith(MARK, from) ? from + MARK.length() : -1;
    }

    /** Whom {@code label} names, as the app shows a name it did not write itself. */
    static Said saidIn(final String label)
    {
        // Android's header has its names isolated already; here each is cleaned anew.
        String said = label.replace(String.valueOf(NameRules.FSI), "").replace(String.valueOf(NameRules.PDI), "");
        for (final String from : FROM)
        {
            if ((said + " ").startsWith(from))
            {
                said = said.length() > from.length() ? said.substring(from.length()).trim() : "";
                break;
            }
        }
        if (isNobody(said))
        {
            return new Said("", null);
        }
        final int dot = said.indexOf(DOT);
        String person = dot < 0 ? said : said.substring(0, dot);
        if (isNobody(person))
        {
            // Nobody, with the group: what a client writes for a member whose authorship nobody confirmed.
            person = "";
        }
        person = isLabel(person) ? NameRules.sanitizeDisplayText(person) : NameRules.sanitizeIncomingName(person);
        if (ReplyHeads.isUnknownWord(person))
        {
            person = "";
        }
        final String group = dot < 0 ? "" : NameRules.sanitizeDisplayText(said.substring(dot + DOT.length()));
        if (isNobody(person))
        {
            // A word for nobody that spaces of another kind, or controls, kept from being one before it was cleaned.
            person = "";
        }
        return new Said(person, group.isEmpty() ? null : group);
    }

    /** A line that names nobody: a word for it, or what an old iOS wrote for a name it did not have. */
    private static boolean isNobody(final String said)
    {
        if (said.isEmpty() || "(null)".equals(said) || "null".equalsIgnoreCase(said))
        {
            return true;
        }
        for (final String nobody : NOBODY)
        {
            if (said.equals(nobody))
            {
                return true;
            }
        }
        return false;
    }

    /** Whether a name a header says is the word a client shows for whoever uses it (not a key's label). */
    static boolean isSelf(final String name)
    {
        return !name.isEmpty() && !isLabel(name) && ReplyHeads.isSelfWord(name);
    }

    /** Whether {@code name} is the app's label of a key ("Member #A1B2C3"), not a name somebody gave themselves. */
    static boolean isLabel(@Nullable final String name)
    {
        return name != null && LABEL.matcher(name).matches();
    }

    /** Spaces and control characters only from {@code from} on, as String.trim takes them. */
    private static boolean isBlank(final String text, final int from)
    {
        for (int i = from; i < text.length(); i++)
        {
            if (text.charAt(i) > ' ')
            {
                return false;
            }
        }
        return true;
    }
}
