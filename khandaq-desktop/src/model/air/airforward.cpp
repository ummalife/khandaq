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

#include "airforward.h"

#include "airpreferences.h"
#include "airreplyheads.h"
#include "src/model/names/namerules.h"

#include <QChar>
#include <QLatin1Char>
#include <QRegularExpression>
#include <QStringList>

#include <algorithm>

namespace {
/**
 * "Forwarded from " as iOS and the desktop write it before the name: English, Russian, Arabic (as
 * iOS writes it and as the desktop does), Chinese (tools/forwards "from").
 */
const QStringList& fromWords()
{
    static const QStringList words = {
        QStringLiteral("Forwarded from "),
        QStringLiteral("\u041f\u0435\u0440\u0435\u0441\u043b\u0430\u043d\u043e \u043e\u0442 "),
        QStringLiteral(
            "\u0645\u0639\u0627\u062f \u062a\u0648\u062c\u064a\u0647\u0647\u0627 \u0645\u0646 "),
        QStringLiteral("\u0623\u064f\u0639\u064a\u062f \u062a\u0648\u062c\u064a\u0647\u0647\u0627 "
                       "\u0645\u0646 "),
        QStringLiteral("\u8f6c\u53d1\u81ea"),
    };
    return words;
}

/**
 * A line that names nobody, as the clients write it in the same languages, alone or before the
 * dot and the group (tools/forwards "nobody").
 */
const QStringList& nobodyWords()
{
    static const QStringList words = {
        QStringLiteral("Forwarded"),
        QStringLiteral("\u041f\u0435\u0440\u0435\u0441\u043b\u0430\u043d\u043e"),
        QStringLiteral("\u0645\u0639\u0627\u062f \u062a\u0648\u062c\u064a\u0647\u0647\u0627"),
        QStringLiteral("\u0623\u064f\u0639\u064a\u062f \u062a\u0648\u062c\u064a\u0647\u0647\u0627"),
        QStringLiteral("\u5df2\u8f6c\u53d1"),
    };
    return words;
}

/** Spaces and controls up to U+0020 only, as the contract trims (Java's String.trim does too). */
bool isTrimmed(QChar one)
{
    return one.unicode() <= 0x20;
}

/** text without the characters up to U+0020 at either end; QString::trimmed takes more. */
QString trimmedOfControls(const QString& text)
{
    int start = 0;
    int end = text.size();
    while (start < end && isTrimmed(text.at(start))) {
        ++start;
    }
    while (end > start && isTrimmed(text.at(end - 1))) {
        --end;
    }
    return text.mid(start, end - start);
}

/** Whether text holds nothing but spaces and controls from from on. */
bool isBlankFrom(const QString& text, int from)
{
    for (int i = from; i < text.size(); ++i) {
        if (!isTrimmed(text.at(i))) {
            return false;
        }
    }
    return true;
}

/** Where the words after the mark of a header line start, for the line at at; -1 for any other. */
int afterMark(const QString& text, int at)
{
    int from = at;
    while (from < text.size()
           && (text.at(from) == QLatin1Char(' ') || text.at(from) == QLatin1Char('\t'))) {
        ++from;
    }
    const QString mark = Air::forwardMark();
    return text.midRef(from).startsWith(mark) ? from + mark.size() : -1;
}

/** A line that names nobody: a word for it, or what an old iOS wrote for a name it did not have. */
bool isNobody(const QString& said)
{
    return said.isEmpty() || said == QLatin1String("(null)")
           || said.compare(QLatin1String("null"), Qt::CaseInsensitive) == 0
           || nobodyWords().contains(said);
}

Air::ForwardLine lineOfSaid(const Air::ForwardSaid& said)
{
    Air::ForwardLine line;
    line.kind = Air::ForwardLine::Kind::Said;
    line.name = said.name;
    line.group = said.group;
    return line;
}

/**
 * A header line as the desktop writes it: the mark, "Forwarded from" and the name, or the word
 * for nobody, then the dot and the group; each value isolated (docs/NAMES.md §6.2).
 */
QString headerLine(const QString& name, const QString& group, const Air::ForwardWords& words)
{
    const QString trimmedGroup = trimmedOfControls(group);
    const QString inGroup =
        trimmedGroup.isEmpty() ? QString() : Air::forwardDot() + Names::isolate(trimmedGroup);
    const QString said =
        name.isEmpty() ? words.nobody + inGroup : words.from.arg(Names::isolate(name) + inGroup);
    return Air::forwardMark() + said + QLatin1Char('\n');
}
} // namespace

namespace Air {

QString forwardMark()
{
    // U+21AA and a space: iOS MessageReplyHelper.forwardMark; it travels and the other clients
    // look for it.
    return QString(QChar(0x21AA)) + QLatin1Char(' ');
}

QString forwardDot()
{
    return QStringLiteral(" \u00b7 ");
}

bool ForwardSaid::operator==(const ForwardSaid& other) const
{
    return name == other.name && group == other.group;
}

bool ForwardSaid::operator!=(const ForwardSaid& other) const
{
    return !(*this == other);
}

bool ForwardLine::operator==(const ForwardLine& other) const
{
    return kind == other.kind && name == other.name && group == other.group;
}

bool ForwardLine::operator!=(const ForwardLine& other) const
{
    return !(*this == other);
}

ForwardHeaders forwardHeaders(const QString& text)
{
    ForwardHeaders headers;
    int at = 0;
    while (headers.said.size() < forwardMaxHeaders) {
        const int start = afterMark(text, at);
        const int end = start < 0 ? -1 : text.indexOf(QLatin1Char('\n'), start);
        const QString label = end < 0 || end - start > forwardHeaderMaxChars
                                  ? QString()
                                  : trimmedOfControls(text.mid(start, end - start));
        if (label.isEmpty()) {
            break;
        }
        headers.said.append(forwardSaidIn(label));
        at = end + 1;
    }
    if (headers.said.isEmpty() || isBlankFrom(text, at)) {
        return ForwardHeaders();
    }
    headers.bodyStart = at;
    return headers;
}

ForwardSaid forwardSaidIn(const QString& label)
{
    // Android's header has its names isolated already; here each is cleaned anew.
    QString said = label;
    said.remove(QChar(Names::firstStrongIsolate));
    said.remove(QChar(Names::popDirectionalIsolate));
    for (const QString& from : fromWords()) {
        if ((said + QLatin1Char(' ')).startsWith(from)) {
            said = said.size() > from.size() ? trimmedOfControls(said.mid(from.size())) : QString();
            break;
        }
    }
    if (isNobody(said)) {
        return ForwardSaid();
    }
    const int dot = said.indexOf(forwardDot());
    QString person = dot < 0 ? said : said.left(dot);
    if (isNobody(person)) {
        // Nobody, with the group: what a client writes for a member nobody confirmed.
        person.clear();
    }
    person = isKeyLabel(person) ? Names::sanitizeDisplayText(person)
                                : Names::sanitizeIncomingName(person);
    if (isNobody(person) || isUnknownWord(person)) {
        // A word for nobody that spaces of another kind, or controls, kept from being one before
        // it was cleaned.
        person.clear();
    }
    ForwardSaid found;
    found.name = person;
    found.group =
        dot < 0 ? QString() : Names::sanitizeDisplayText(said.mid(dot + forwardDot().size()));
    return found;
}

bool isForwardSelf(const QString& name)
{
    return !name.isEmpty() && !isKeyLabel(name) && isSelfWord(name);
}

bool isKeyLabel(const QString& name)
{
    // Any character but the line break the header ends at, as the reference reads it.
    static const QRegularExpression label(QRegularExpression::anchoredPattern(
                                              QStringLiteral(".+ #[0-9A-F]{6}")),
                                          QRegularExpression::DotMatchesEverythingOption);
    return label.match(name).hasMatch();
}

namespace {
ForwardShown shownOf(ForwardWhere where, bool ours, bool confirmed, const ForwardHeaders& headers,
                     const std::function<QString()>& ownName)
{
    ForwardShown shown;
    shown.ours = ours;
    if (headers.said.isEmpty()) {
        return shown;
    }
    shown.bodyStart = headers.bodyStart;
    const ForwardSaid& outer = headers.said.first();
    if (where == ForwardWhere::Saved) {
        // Every row of Saved Messages is ours: one with a header is of whom it names, on their
        // side, and one whose header names us is ours, with no line.
        shown.ours = isForwardSelf(outer.name);
        if (!shown.ours) {
            shown.line = lineOfSaid(outer);
        }
        return shown;
    }
    if (!isForwardSelf(outer.name)) {
        shown.line = lineOfSaid(outer);
        return shown;
    }
    // An older client wrote its word for whoever used it over a message of its own: the author
    // of this one.
    if (ours) {
        shown.line.kind = ForwardLine::Kind::You;
        return shown;
    }
    const QString name = confirmed && ownName ? carriedName(ownName()) : QString();
    shown.line.kind = name.isEmpty() ? ForwardLine::Kind::AuthorLabel : ForwardLine::Kind::Author;
    shown.line.name = name;
    return shown;
}
} // namespace

ForwardShown showForward(ForwardWhere where, bool ours, bool confirmed, const QString& text,
                         const std::function<QString()>& ownName)
{
    return shownOf(where, ours, confirmed, forwardHeaders(text), ownName);
}

ForwardShown showForwardLine(ForwardWhere where, bool ours, bool confirmed, const QString& text,
                             const std::function<QString()>& ownName)
{
    return shownOf(where, ours, confirmed, forwardLineHeaders(text), ownName);
}

ForwardHeaders forwardLineHeaders(const QString& text)
{
    const ForwardHeaders full = forwardHeaders(text);
    if (!full.said.isEmpty()) {
        return full;
    }
    ForwardHeaders headers;
    int at = 0;
    while (headers.said.size() < forwardMaxHeaders) {
        const int start = afterMark(text, at);
        if (start < 0) {
            break;
        }
        const int newline = text.indexOf(QLatin1Char('\n'), start);
        const int end = newline < 0 ? text.size() : newline;
        const QString label = end - start > forwardHeaderMaxChars
                                  ? QString()
                                  : trimmedOfControls(text.mid(start, end - start));
        if (label.isEmpty()) {
            break;
        }
        headers.said.append(forwardSaidIn(label));
        at = std::min(end + 1, static_cast<int>(text.size()));
    }
    if (headers.said.isEmpty() || !isBlankFrom(text, at)) {
        return ForwardHeaders();
    }
    headers.bodyStart = text.size();
    return headers;
}

ForwardWords englishForwardWords()
{
    ForwardWords words;
    words.from = QStringLiteral("Forwarded from %1");
    words.nobody = QStringLiteral("Forwarded");
    return words;
}

ForwardWords readableForwardWords(const ForwardWords& words, const QString& language)
{
    if (wireLanguage(language) == QLatin1String("en")) {
        return englishForwardWords();
    }
    const QString probe = QStringLiteral("Amina");
    ForwardSaid named;
    named.name = probe;
    ForwardSaid nobodyInGroup;
    nobodyInGroup.group = QStringLiteral("Lessons");
    const bool from = words.from.contains(QLatin1String("%1"))
                      && forwardSaidIn(trimmedOfControls(words.from.arg(probe))) == named;
    const bool nobody =
        !trimmedOfControls(words.nobody).isEmpty()
        && forwardSaidIn(trimmedOfControls(words.nobody)) == ForwardSaid()
        && forwardSaidIn(trimmedOfControls(words.nobody) + forwardDot() + nobodyInGroup.group)
               == nobodyInGroup;
    return from && nobody ? words : englishForwardWords();
}

QString writeForward(const ForwardRow& row, bool toSaved, const ForwardWords& words)
{
    const ForwardHeaders headers = forwardHeaders(row.text);
    const QString body = headers.said.isEmpty() ? row.text : row.text.mid(headers.bodyStart);
    if (isBlankFrom(body, 0)) {
        return QString();
    }
    if (row.ours) {
        if (!headers.said.isEmpty() && !isForwardSelf(headers.said.first().name)) {
            // A forward of ours: this device wrote its line by the key of the author, and it goes
            // on as it is.
            const ForwardSaid& outer = headers.said.first();
            return headerLine(outer.name, toSaved ? outer.group : QString(), words) + body;
        }
        return toSaved ? body : headerLine(carriedName(row.ownName), QString(), words) + body;
    }
    const QString group = toSaved && row.from == ForwardWhere::Group ? row.groupTitle : QString();
    if (!row.confirmed) {
        return headerLine(QString(), group, words) + body;
    }
    const QString name = carriedName(row.ownName);
    return headerLine(name.isEmpty() ? row.authorLabel : name, group, words) + body;
}

QString writeForwardLine(const ForwardRow& row, const QString& line, const QString& words,
                         bool toSaved, const ForwardWords& forwardWords)
{
    // The header of the line it has here takes the place of the text of the row, its words a
    // character that is no space, which writeForward keeps after the header it writes.
    const ForwardHeaders headers = forwardLineHeaders(line);
    QString head = headers.said.isEmpty() ? QString() : line.left(headers.bodyStart);
    if (!head.isEmpty() && !head.endsWith(QLatin1Char('\n'))) {
        head += QLatin1Char('\n');
    }
    ForwardRow asText = row;
    asText.text = head + QChar(0x2063);
    const QString written = writeForward(asText, toSaved, forwardWords);
    if (written.isNull()) {
        return QString();
    }
    const QString header = written.left(written.size() - 1);
    if (isBlankFrom(words, 0)) {
        // The header alone, without the line break after its last line.
        return header.isEmpty() ? QString() : header.left(header.size() - 1);
    }
    return header + words;
}

} // namespace Air
