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

#include "airreplytarget.h"

#include <QChar>

#include <limits>

namespace {
constexpr qint64 unknownDistance = std::numeric_limits<qint64>::max();
/** The ellipsis that ends a quote cut short (replyQuote). */
constexpr ushort ellipsis = 0x2026;

/** White space as Java tells it (Character.isWhitespace or isSpaceChar), as Android reads it. */
bool isSpace(QChar c)
{
    const ushort u = c.unicode();
    const QChar::Category category = c.category();
    return category == QChar::Separator_Space || category == QChar::Separator_Line
           || category == QChar::Separator_Paragraph || (u >= 0x09 && u <= 0x0D)
           || (u >= 0x1C && u <= 0x1F);
}

/** A control character of ISO 6429, as Java's Character.isISOControl tells it. */
bool isControl(QChar c)
{
    const ushort u = c.unicode();
    return u <= 0x1F || (u >= 0x7F && u <= 0x9F);
}

/** The tail of the author a head names, as a row's is compared with it. */
QString headTail(const Air::ReplyMeta& head)
{
    return head.authorKey.trimmed().toUpper();
}

/** The quoted words of a reply, ready to compare. */
struct Quote
{
    /** The words as the quote has them, its ellipsis kept; empty when it has none. */
    QString whole;
    /** The words before the ellipsis of a quote cut short; empty when it is not cut. */
    QString start;

    explicit Quote(const QString& quoted)
        : whole{Air::replyOneLine(quoted)}
    {
        if (whole.size() > Air::replyShortestCutQuote && whole.endsWith(QChar(ellipsis))) {
            start = whole.left(whole.size() - 1).trimmed();
        }
    }

    bool saidBy(const QString& words) const
    {
        if (whole.isEmpty() || words.isEmpty()) {
            return false;
        }
        const QString said = Air::replyOneLine(words);
        return said == whole || (!start.isEmpty() && said.startsWith(start));
    }
};
} // namespace

namespace Air {

qint64 ReplyRow::distanceTo(qint64 timeMs) const
{
    qint64 nearest = unknownDistance;
    if (sentMs > 0) {
        nearest = qAbs(sentMs - timeMs);
    }
    if (receivedMs > 0) {
        nearest = qMin(nearest, qAbs(receivedMs - timeMs));
    }
    return nearest;
}

QString replyOneLine(const QString& text)
{
    QString cleaned = text;
    cleaned.remove(QStringLiteral("[KQ/end]")).remove(QStringLiteral("[KQ|"));
    QString out;
    out.reserve(cleaned.size());
    bool space = false;
    for (const QChar c : cleaned) {
        if (isSpace(c)) {
            space = !out.isEmpty();
            continue;
        }
        if (isControl(c)) {
            continue;
        }
        if (space) {
            out.append(QLatin1Char(' '));
            space = false;
        }
        out.append(c);
    }
    return out;
}

bool quoteSays(const QString& quoted, const QString& words)
{
    return Quote(quoted).saidBy(words);
}

int findReplyTarget(const QVector<ReplyRow>& rows, const ReplyMeta& head)
{
    const bool hasTime = head.timeMs > 0;
    const QString tail = headTail(head);
    const Quote quote(head.words);
    int best = -1;
    int bestRank = -1;
    qint64 bestDistance = unknownDistance;
    for (int i = 0; i < rows.size(); ++i) {
        const ReplyRow& row = rows.at(i);
        const qint64 distance = hasTime ? row.distanceTo(head.timeMs) : unknownDistance;
        // On the device that wrote the reply its id is the message's own, when the time agrees: an
        // id of another device names another message (KHANDAQ #197).
        if (head.localId > 0 && row.localId == head.localId
            && (!hasTime || distance <= replySameTimeMs)) {
            return i;
        }
        if (!hasTime || distance > replySameWordsMs) {
            continue;
        }
        const bool sameWords = quote.saidBy(row.words);
        if (!sameWords && distance > replySameTimeMs) {
            continue;
        }
        const int author = tail.isEmpty() ? 1 : (tail == row.authorTail.toUpper() ? 2 : 0);
        const int rank = (sameWords ? 4 : 0) + author;
        if (rank > bestRank || (rank == bestRank && distance < bestDistance)) {
            best = i;
            bestRank = rank;
            bestDistance = distance;
        }
    }
    return best;
}

bool replyTargetSettled(const ReplyRow& row, const ReplyMeta& head)
{
    const bool hasTime = head.timeMs > 0;
    if (head.localId > 0 && row.localId == head.localId
        && (!hasTime || row.distanceTo(head.timeMs) <= replySameTimeMs)) {
        return true;
    }
    const QString tail = headTail(head);
    return Quote(head.words).saidBy(row.words)
           && (tail.isEmpty() || tail == row.authorTail.toUpper());
}

bool replyTargetDeleted(const ReplyMeta& head, const QVector<DeletedTarget>& deleted,
                        const QVector<ReplyRow>& near)
{
    if (head.timeMs <= 0 || deleted.isEmpty()) {
        return false;
    }
    const QString tail = headTail(head);
    const auto byAuthor = [&tail](const QString& authorTail) {
        return tail.isEmpty() || authorTail.toUpper() == tail;
    };
    qint64 nearestDeleted = unknownDistance;
    for (const DeletedTarget& target : deleted) {
        const qint64 apart = qAbs(target.timeMs - head.timeMs);
        if (target.timeMs > 0 && apart <= replySameTimeMs && byAuthor(target.authorTail)) {
            nearestDeleted = qMin(nearestDeleted, apart);
        }
    }
    if (nearestDeleted == unknownDistance) {
        return false;
    }
    const Quote quote(head.words);
    qint64 nearestHere = unknownDistance;
    for (const ReplyRow& row : near) {
        const qint64 apart = row.distanceTo(head.timeMs);
        if (apart > replySameTimeMs || !byAuthor(row.authorTail)) {
            continue;
        }
        // The message the head names is still here.
        if ((head.localId > 0 && row.localId == head.localId) || quote.saidBy(row.words)) {
            return false;
        }
        nearestHere = qMin(nearestHere, apart);
    }
    return nearestDeleted < nearestHere;
}

} // namespace Air
