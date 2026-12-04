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

#include "airgroupsettings.h"

#include "src/model/air/aircommunity.h"
#include "src/model/air/airnewmemberhistory.h"
#include "src/widget/air/airstrings.h"

#include <QStringList>
#include <QVector>

#include <algorithm>

namespace Air {

namespace {

// TOX_GROUP_CHAT_ID_SIZE.
constexpr int chatIdSize = 32;

/** The bytes the text is the hex of; empty when it is not only hex digits, in pairs. */
QByteArray fromWholeHex(const QString& hex)
{
    const QByteArray bytes = QByteArray::fromHex(hex.toLatin1());
    // fromHex() skips what is no hex digit: only what comes back the same is hex.
    const bool whole = QString::fromLatin1(bytes.toHex()).compare(hex, Qt::CaseInsensitive) == 0;
    return whole ? bytes : QByteArray();
}

} // namespace

int groupPeerLimit(const QString& typed)
{
    const QVector<uint> digits = typed.trimmed().toUcs4();
    if (digits.isEmpty() || digits.size() > groupPeerLimitMaxChars) {
        return 0;
    }
    int value = 0;
    for (const uint digit : digits) {
        if (QChar::category(digit) != QChar::Number_DecimalDigit) {
            return 0;
        }
        value = value * 10 + QChar::digitValue(digit);
    }
    return value >= 1 && value <= groupPeerLimitMax ? value : 0;
}

bool isGroupFull(int peers, int limit)
{
    return limit > 0 && peers >= limit;
}

QString cleanGroupPassword(const QString& typed)
{
    return typed.trimmed();
}

QByteArray groupPasswordBytes(const QString& typed)
{
    return cleanGroupPassword(typed).toUtf8();
}

bool groupPasswordFits(const QString& typed)
{
    return groupPasswordBytes(typed).size() <= groupPasswordLimitBytes;
}

constexpr int GroupJoinRefusals::retryDelays;
const qint64 GroupJoinRefusals::retryDelaysMs[retryDelays] = {20 * 1000, 60 * 1000, 3 * 60 * 1000,
                                                              10 * 60 * 1000};

bool GroupJoinRefusals::note(const QByteArray& chatId, GroupRefusal reason, bool member,
                             qint64 nowMs)
{
    Refusal& refusal = refusals[chatId];
    const bool first = refusal.times == 0 || refusal.reason != reason;
    refusal.times = first ? 1 : qMin(refusal.times + 1, retryDelays);
    refusal.reason = reason;
    refusal.dueMs = reason == GroupRefusal::InvalidPassword && !member
                        ? -1
                        : nowMs + retryDelaysMs[refusal.times - 1];
    return first;
}

bool GroupJoinRefusals::holds(const QByteArray& chatId) const
{
    return refusals.contains(chatId);
}

QList<QByteArray> GroupJoinRefusals::takeDue(qint64 nowMs)
{
    QList<QByteArray> due;
    for (auto it = refusals.begin(); it != refusals.end(); ++it) {
        if (it->dueMs < 0 || nowMs < it->dueMs) {
            continue;
        }
        // A try nobody answers: nobody who could is online.
        it->dueMs = nowMs + retryDelaysMs[retryDelays - 1];
        due.append(it.key());
    }
    std::sort(due.begin(), due.end());
    return due;
}

bool GroupJoinRefusals::asksPassword(const QByteArray& chatId) const
{
    const auto it = refusals.constFind(chatId);
    return it != refusals.constEnd() && it->reason == GroupRefusal::InvalidPassword;
}

void GroupJoinRefusals::forget(const QByteArray& chatId)
{
    refusals.remove(chatId);
}

QString GroupPasswords::store(const QHash<QByteArray, QByteArray>& passwords)
{
    QStringList lines;
    for (auto it = passwords.constBegin(); it != passwords.constEnd(); ++it) {
        lines.append(QString::fromLatin1(it.key().toHex()).toUpper() + QLatin1Char(' ')
                     + QString::fromLatin1(it.value().toHex()).toUpper());
    }
    // A hash has no order of its own: the same passwords are stored as the same text.
    lines.sort();
    return lines.join(QLatin1Char('\n'));
}

QHash<QByteArray, QByteArray> GroupPasswords::parseStore(const QString& stored)
{
    QHash<QByteArray, QByteArray> passwords;
    for (const QString& line : stored.split(QLatin1Char('\n'))) {
        const QStringList parts = line.trimmed().split(QLatin1Char(' '));
        if (parts.size() != 2) {
            continue;
        }
        const QByteArray chatId = fromWholeHex(parts.at(0));
        const QByteArray password = fromWholeHex(parts.at(1));
        if (chatId.size() != chatIdSize || password.isEmpty()
            || password.size() > groupPasswordLimitBytes || passwords.contains(chatId)) {
            continue;
        }
        passwords.insert(chatId, password);
    }
    return passwords;
}

bool NewMemberHistorySetting::offered(const QByteArray& groupChatId, bool founder)
{
    return founder && !Community::isCommunity(groupChatId);
}

bool NewMemberHistorySetting::isVisible(int held)
{
    return held == NewMemberHistory::settingVisible;
}

NewMemberHistorySetting::Note NewMemberHistorySetting::noteOf(bool visible, bool publicGroup)
{
    if (visible) {
        return Note::Visible;
    }
    return publicGroup ? Note::HiddenPublic : Note::HiddenPrivate;
}

QString NewMemberHistorySetting::noteText(Note note)
{
    using AirStrings::Text;
    switch (note) {
    case Note::Visible: {
        constexpr qint64 daySeconds = 86400;
        // The words around the numbers are written for 500 and 7 (contract, section 6).
        return AirStrings::text(Text::GroupNewMemberHistoryVisibleNote)
            .arg(AirStrings::appNumber(NewMemberHistory::mostRows),
                 AirStrings::appNumber(NewMemberHistory::windowSeconds / daySeconds));
    }
    case Note::HiddenPublic:
        return AirStrings::text(Text::GroupNewMemberHistoryPublicNote);
    case Note::HiddenPrivate:
        break;
    }
    return AirStrings::text(Text::GroupNewMemberHistoryPrivateNote);
}

} // namespace Air
