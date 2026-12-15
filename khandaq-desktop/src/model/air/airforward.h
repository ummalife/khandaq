/*
    Copyright © 2026 by The Khandaq Project

    This file is part of Khandaq, a Qt-based graphical interface for Tox.

    Khandaq is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Khandaq is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with Khandaq.  If not, see <http://www.gnu.org/licenses/>.
*/

#pragma once

#include <QString>
#include <QVector>

#include <functional>

/**
 * KHANDAQ (02.12.2026, inbox #113): a forwarded message (design/DESIGN.md, "A forwarded message";
 * the cases the clients share are tools/forwards/forward_vectors.json). Its text travels, and is
 * kept, with header lines in front: the mark and a name, as Android writes it ("Amina", or "Amina",
 * the dot and the group), or the mark and "Forwarded from Amina" in the language of who wrote it,
 * as iOS and the desktop do. A chat shows the words under one line that says whom they came from;
 * a forward writes one header over them.
 */
namespace Air {

/** Opens a header line, U+21AA and a space (iOS MessageReplyHelper.forwardMark); it travels. */
QString forwardMark();

/** Between a member and the group in a header line. */
QString forwardDot();

/** A line longer than this is words, not a header: no name and no group are as long. */
constexpr int forwardHeaderMaxChars = 512;
/** A text shows at most this many header lines as such; what follows them stays words. */
constexpr int forwardMaxHeaders = 3;

/** Whom a header line names: the person, empty for nobody, and the group, empty for none. */
struct ForwardSaid
{
    QString name;
    QString group;

    bool operator==(const ForwardSaid& other) const;
    bool operator!=(const ForwardSaid& other) const;
};

/** The header lines that open a text, the outer first, and where the words after them start. */
struct ForwardHeaders
{
    QVector<ForwardSaid> said;
    /** Where the words start in the text; 0 for a text that is no forward. */
    int bodyStart = 0;
};

/**
 * The header lines that open text: lines that start with the mark (after spaces or tabs), end
 * with a line break, are at most 512 characters long and say something once trimmed of the
 * characters up to U+0020; at most three of them, and only when words follow. None for any other
 * text.
 */
ForwardHeaders forwardHeaders(const QString& text);

/**
 * Whom the words of a header line after its mark name: the name cleaned as a name (docs/NAMES.md
 * 5.2), the label of a key kept as it is, the group cleaned as a text that is shown; a word for
 * nobody, before the name is cleaned or after, names nobody.
 */
ForwardSaid forwardSaidIn(const QString& label);

/** Whether a name a header says is the word a client shows for whoever uses it (NAMES.md 5.5). */
bool isForwardSelf(const QString& name);

/** Whether name is the app's label of a key ("Member #A1B2C3"), not a name anybody gave themselves. */
bool isKeyLabel(const QString& name);

/** The chat a message stands in. */
enum class ForwardWhere
{
    Saved,
    Person,
    Group,
};

/** The line over the words of a forwarded message. */
struct ForwardLine
{
    enum class Kind
    {
        /** No line. */
        None,
        /** Whom the header says: name (empty for nobody), group. */
        Said,
        /** The author of the message by the name they gave themselves, name. */
        Author,
        /** The author of the message by the label of their key, name once the chat fills it in. */
        AuthorLabel,
        /** Our word for whoever uses this device, which is shown and never written. */
        You,
    };

    Kind kind = Kind::None;
    QString name;
    QString group;

    bool operator==(const ForwardLine& other) const;
    bool operator!=(const ForwardLine& other) const;
};

/** How a chat shows a text: on our side or theirs, the line over its words, where they start. */
struct ForwardShown
{
    bool ours = false;
    ForwardLine line;
    int bodyStart = 0;
};

/**
 * How a chat shows text ("reads"). Every row of Saved Messages is ours: one with a header is of
 * whom it names, on their side, and one whose header names us is ours, with no line. Elsewhere the
 * side is the message's, and a header that names somebody in words is shown as it says, whoever's
 * message it is; a header with the word an older client wrote for whoever used it, over a message
 * of its own, names the author of the message: "You" for ours, else by the name they gave
 * themselves (ownName, asked only then) when they are confirmed, else by the label of their key.
 */
ForwardShown showForward(ForwardWhere where, bool ours, bool confirmed, const QString& text,
                         const std::function<QString()>& ownName);

/** The words of this device that a header is written in. */
struct ForwardWords
{
    /** "Forwarded from %1". */
    QString from;
    /** A header that names nobody: "Forwarded". */
    QString nobody;
};

/** The words of a header in English, which every client reads. */
ForwardWords englishForwardWords();

/**
 * words when every client reads them as they mean them (a language of the contract); the English
 * ones otherwise, so that a header written in another language never reads as a name. KHANDAQ
 * (task 25, batch 0, decision 5): and the English ones whenever the writer's interface `language`
 * is not one the clients out there read (Air::wireLanguage), whatever its words are.
 */
ForwardWords readableForwardWords(const ForwardWords& words, const QString& language);

/** What a forward needs to know of a row it sends on. */
struct ForwardRow
{
    ForwardWhere from = ForwardWhere::Person;
    /** The row is ours; every row of Saved Messages is. */
    bool ours = false;
    /** The name its author gave themselves, as this device knows them by their key; ours: our own. */
    QString ownName;
    /** Its author is confirmed: a member whose authorship nobody confirmed is not, nor a service line. */
    bool confirmed = true;
    /** The label of the key of its author ("Member #A1B2C3"), for one with no name of their own. */
    QString authorLabel;
    /** What the row says. */
    QString text;
    /** The title of its group, for a row of a group. */
    QString groupTitle;
};

/**
 * What a forward of row sends ("writes"): one header over its words, or none; a null string when
 * it has no words. Every header the text had goes, but the one a forward of ours wrote, which goes
 * on as it is. A row of theirs goes under the name its author gave themselves, never an alias,
 * under no name when nobody confirmed them, under the label of their key when they have no name
 * of their own; ours under our own name, or none, and into Saved Messages with no header at all.
 * Into Saved Messages the header of a member's row names the group too; to people never.
 */
QString writeForward(const ForwardRow& row, bool toSaved, const ForwardWords& words);

// ---- the line of a forwarded file (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171) ----

/**
 * The header lines that open the line of a forwarded file, text: as forwardHeaders reads them, but
 * the words after them may be none, the last header line ending where the text does. None for a
 * text that opens with no header line; bodyStart is where its words start, the text's length for
 * none.
 */
ForwardHeaders forwardLineHeaders(const QString& text);

/**
 * How a chat shows the line text of a file: as showForward shows a text, with no words needed; the
 * side of the file, the line over it, and bodyStart where the words of its caption start.
 */
ForwardShown showForwardLine(ForwardWhere where, bool ours, bool confirmed, const QString& text,
                             const std::function<QString()>& ownName);

/**
 * The line a forward of a file of row sends (tools/forwards "lines"): the header writeForward
 * writes for a text of the row, from the line it has here, line (empty for none), then words, the
 * caption of a picture or an album (empty for none), or the header alone without the line break
 * after it. A null string when nothing goes: a file of ours into Saved Messages with no words. A
 * result that opens with no header line is no line: the words of a caption alone.
 */
QString writeForwardLine(const ForwardRow& row, const QString& line, const QString& words,
                         bool toSaved, const ForwardWords& forwardWords);

} // namespace Air
