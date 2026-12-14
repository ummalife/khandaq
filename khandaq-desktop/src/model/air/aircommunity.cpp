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

#include "aircommunity.h"

#include "src/model/air/airlargefiles.h"
#include "src/model/air/airlocalstore.h"
#include "src/model/air/airmodel.h"
#include "src/model/air/airsounds.h"

#include <QDebug>
#include <QtGlobal>

namespace Air {

namespace {
/** Lines of a mail end with CRLF (RFC 6068), whatever ended them before. */
QString mailLines(QString text)
{
    text.replace(QStringLiteral("\r\n"), QStringLiteral("\n"));
    text.replace(QLatin1Char('\r'), QLatin1Char('\n'));
    return text.replace(QLatin1Char('\n'), QStringLiteral("\r\n"));
}

QString encoded(const QString& text)
{
    return QString::fromLatin1(QUrl::toPercentEncoding(text));
}
} // namespace

QString SupportMail::subject() const
{
    return QStringLiteral("Khandaq %1 (%2)").arg(version, system);
}

QString SupportMail::body() const
{
    return QStringLiteral("OS: %1\nKhandaq version: %2 (%3)\ntoxcore: %4\n\n")
        .arg(system, version, build, toxcore);
}

QUrl SupportMail::url() const
{
    QUrl url;
    url.setScheme(QStringLiteral("mailto"));
    url.setPath(QString::fromLatin1(reportAddress));
    url.setQuery(QStringLiteral("subject=") + encoded(subject()) + QStringLiteral("&body=")
                 + encoded(mailLines(body())));
    return url;
}

QString SupportMail::copied() const
{
    return QString::fromLatin1(reportAddress) + QStringLiteral("\n\n") + body();
}

QUrl reportMailUrl(const GroupReport& report)
{
    const QString group = report.groupName.simplified();
    const QString author =
        report.authorKey.isEmpty() ? QStringLiteral("unknown") : report.authorKey.left(8).toUpper();
    // Every line but the text, which is never cut.
    const QString head = QStringLiteral("Group: %1\nAuthor: %2\nTime: %3\nMessage:\n")
                             .arg(group, author, report.time.toUTC().toString(Qt::ISODate));
    const QString subject = encoded(QStringLiteral("Report: %1").arg(group));
    const auto mailWith = [&report, &head, &subject](int textEnd) {
        QUrl url;
        url.setScheme(QStringLiteral("mailto"));
        url.setPath(QString::fromLatin1(reportAddress));
        url.setQuery(QStringLiteral("subject=") + subject + QStringLiteral("&body=")
                     + encoded(mailLines(head + report.text.left(textEnd))));
        return url;
    };
    // As many characters of the text as keep the mail within reportUrlLimit, reportTextLimit at
    // most. The mail only grows with the text, so halving finds them: the mail with the first
    // "fits" characters is taken, as none at all is whatever its length; with "tooMany" it is not.
    const QVector<int> ends = characterEnds(report.text, reportTextLimit);
    int fits = 0;
    int tooMany = ends.size();
    while (tooMany - fits > 1) {
        const int middle = (fits + tooMany) / 2;
        if (mailWith(ends.at(middle)).toEncoded().size() <= reportUrlLimit) {
            fits = middle;
        } else {
            tooMany = middle;
        }
    }
    return mailWith(ends.at(fits));
}

namespace Community {

QByteArray chatId()
{
    return QByteArray::fromHex(QByteArray(chatIdHex));
}

bool isCommunity(const QByteArray& groupChatId)
{
    return groupChatId == chatId();
}

QString groupTitle(const QByteArray& groupChatId, const QString& title)
{
    return isCommunity(groupChatId) ? QString::fromLatin1(name) : title;
}

bool shouldAutoJoin(bool connected, bool autoJoinDone, bool left, bool alreadyInGroup)
{
    return connected && !autoJoinDone && !left && !alreadyInGroup;
}

bool qaSkipsAutoJoin(bool debugBuild, const QByteArray& value)
{
    return debugBuild && !value.isEmpty() && value != QByteArrayLiteral("0");
}

bool qaSkipsAutoJoinHere()
{
#ifdef NDEBUG
    constexpr bool debugBuild = false;
#else
    constexpr bool debugBuild = true;
#endif
    return qaSkipsAutoJoin(debugBuild, qgetenv(qaNoCommunityVariable));
}

QByteArray qaCommunity(bool debugBuild, const QByteArray& value)
{
    if (!debugBuild) {
        return QByteArray();
    }
    // Only the white space a file or a shell leaves round it: a space, a tab, a line break.
    int from = 0;
    int to = value.size();
    const auto space = [](char c) { return c == ' ' || c == '\t' || c == '\r' || c == '\n'; };
    while (from < to && space(value.at(from))) {
        ++from;
    }
    while (to > from && space(value.at(to - 1))) {
        --to;
    }
    const QByteArray id = value.mid(from, to - from);
    if (id.size() != 64) {
        return QByteArray();
    }
    for (const char c : id) {
        if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F'))) {
            return QByteArray();
        }
    }
    return QByteArray::fromHex(id);
}

QByteArray qaCommunityHere()
{
#ifdef NDEBUG
    constexpr bool debugBuild = false;
#else
    constexpr bool debugBuild = true;
#endif
    return qaCommunity(debugBuild, qgetenv(qaCommunityVariable));
}

bool explainsItself(const QByteArray& groupChatId, const QByteArray& qa)
{
    if (groupChatId.isEmpty()) {
        return false;
    }
    return isCommunity(groupChatId) || (!qa.isEmpty() && groupChatId == qa);
}

bool explainsItself(const QByteArray& groupChatId)
{
    return explainsItself(groupChatId, qaCommunityHere());
}

Hint hintOf(bool explains, bool member, bool seen)
{
    Hint hint;
    hint.section = explains && member;
    hint.card = hint.section && !seen;
    return hint;
}

bool autoJoin(LocalStore& store, bool connected, bool alreadyInGroup,
              const std::function<bool()>& join)
{
    if (qaSkipsAutoJoinHere()) {
        qDebug() << "Khandaq Community is not joined by itself:" << qaNoCommunityVariable
                 << "is set in this Debug build";
        return false;
    }
    if (!shouldAutoJoin(connected, store.communityAutoJoinDone(), store.communityLeft(),
                        alreadyInGroup)) {
        return false;
    }
    if (!join()) {
        return false;
    }
    store.setCommunityAutoJoinDone();
    return true;
}

bool restoreSound(LocalStore& store)
{
    if (store.communitySoundRestored()) {
        return false;
    }
    bool unmuted = false;
    // The key of a group's mute is its chat id, as the dossier's switch keeps it. KHANDAQ (sounds
    // v2, 30.11.2026): only a mute for good is the join's; a mute for a time only the person sets,
    // and it stays (docs/SOUNDS.md, rule 11).
    const QString key = QString::fromLatin1(chatIdHex);
    if (store.communityAutoJoinDone() && !store.communityLeft()
        && store.mutedUntil(key) >= Sounds::mutedForever) {
        store.setMutedUntil(0, key);
        unmuted = true;
    }
    store.setCommunitySoundRestored();
    return unmuted;
}

bool noteGroupLeft(LocalStore& store, const QByteArray& groupChatId)
{
    return isCommunity(groupChatId) && store.setCommunityLeft();
}

bool noteGroupHere(LocalStore& store, const QByteArray& groupChatId)
{
    return isCommunity(groupChatId) && store.setCommunityAutoJoinDone();
}

} // namespace Community
} // namespace Air
