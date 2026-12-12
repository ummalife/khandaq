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

#include "airmessagelinks.h"

#include "src/chatlog/textformatter.h"

#include <QRegularExpression>

#include <algorithm>

namespace Air {
namespace {
/** Words that QString::toHtmlEscaped escaped, and nothing more. */
QString unescaped(QString html)
{
    html.replace(QLatin1String("&lt;"), QLatin1String("<"));
    html.replace(QLatin1String("&gt;"), QLatin1String(">"));
    html.replace(QLatin1String("&quot;"), QLatin1String("\""));
    // The last: "&amp;lt;" is the words "&lt;".
    html.replace(QLatin1String("&amp;"), QLatin1String("&"));
    return html;
}

/** Those the bubble makes: ChatMessage::createBody escapes the words, then highlights them. */
QVector<MessageLink> shownLinks(const QString& words)
{
    static const QRegularExpression anchor(QStringLiteral("<a href=\"([^\"]*)\">([^<]*)</a>"));
    const QString html = TextFormatter::highlightURI(words.toHtmlEscaped());
    QVector<MessageLink> links;
    int start = 0;
    int read = 0;
    QRegularExpressionMatchIterator anchors = anchor.globalMatch(html);
    while (anchors.hasNext()) {
        const QRegularExpressionMatch match = anchors.next();
        start += unescaped(html.mid(read, match.capturedStart() - read)).size();
        read = match.capturedEnd();
        const QString address = unescaped(match.captured(2));
        links.append(MessageLink(start, address, unescaped(match.captured(1))));
        start += address.size();
    }
    return links;
}

/** The start of words, without the part of a word the cut falls in. */
QString searched(const QString& words)
{
    if (words.size() <= maxLinkWords) {
        return words;
    }
    int end = maxLinkWords;
    while (end > 0 && !words.at(end).isSpace()) {
        --end;
    }
    return words.left(end);
}
} // namespace

MessageLink::MessageLink(int start_, const QString& address_, const QString& target_)
    : start{start_}
    , address{address_}
    , target{target_}
{
}

QVector<MessageLink> messageLinks(const QString& words)
{
    return shownLinks(searched(words));
}

QVector<MessageLink> bubbleLinks(const QString& words)
{
    return shownLinks(words);
}

const MessageLink* pressedLink(const QVector<MessageLink>& links, const QString& target)
{
    if (target.isEmpty()) {
        return nullptr;
    }
    const auto found = std::find_if(links.begin(), links.end(), [&target](const MessageLink& link) {
        return link.target == target;
    });
    return found == links.end() ? nullptr : &*found;
}

QString linkToCopy(const QVector<MessageLink>& links, const QString& pressedTarget)
{
    if (links.isEmpty()) {
        return QString();
    }
    const MessageLink* const pressed = pressedLink(links, pressedTarget);
    return pressed ? pressed->address : links.first().address;
}

} // namespace Air
