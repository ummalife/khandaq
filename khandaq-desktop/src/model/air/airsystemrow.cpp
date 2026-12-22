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

#include "airsystemrow.h"

#include "src/core/toxpk.h"
#include "src/model/air/airautodelete.h"
#include "src/widget/air/airstrings.h"

#include <algorithm>

namespace Air {

namespace {
/** A key as rows keep it: 64 hexadecimal digits, in upper case here. */
bool isKey(const QString& key)
{
    return key.size() == 64 && std::all_of(key.cbegin(), key.cend(), [](QChar c) {
               return (c >= QLatin1Char('0') && c <= QLatin1Char('9'))
                      || (c >= QLatin1Char('A') && c <= QLatin1Char('F'));
           });
}

SystemRowArg words(const QString& text)
{
    SystemRowArg arg;
    arg.text = text;
    return arg;
}

SystemRowArg name(const QString& text, const QString& key,
                  Names::Role role = Names::Role::Member)
{
    SystemRowArg arg;
    arg.kind = SystemRowPart::Kind::Name;
    arg.text = text;
    arg.key = key;
    arg.role = role;
    return arg;
}

SystemRowArg value(const QString& text)
{
    SystemRowArg arg;
    arg.kind = SystemRowPart::Kind::Value;
    arg.text = text;
    return arg;
}

/** Adds words to the row, to the words before them when those are words too. */
void addWords(SystemRow& row, const QString& text)
{
    if (text.isEmpty()) {
        return;
    }
    if (!row.parts.isEmpty() && row.parts.last().kind == SystemRowPart::Kind::Words) {
        row.parts.last().text += text;
        return;
    }
    SystemRowPart part;
    part.text = text;
    row.parts.append(part);
}
} // namespace

QString SystemRow::text() const
{
    QString all;
    for (const SystemRowPart& part : parts) {
        all += part.text;
    }
    return all;
}

QString SystemRow::plainText() const
{
    QString all;
    for (const SystemRowPart& part : parts) {
        all += part.kind == SystemRowPart::Kind::Words ? part.text : part.plain;
    }
    return all;
}

QVector<SystemRowName> SystemRow::names() const
{
    QVector<SystemRowName> found;
    int start = 0;
    for (int i = 0; i < parts.size(); ++i) {
        const SystemRowPart& part = parts.at(i);
        if (part.kind == SystemRowPart::Kind::Name) {
            SystemRowName shown;
            shown.part = i;
            shown.start = start;
            shown.length = part.text.size();
            shown.key = part.key;
            shown.name = part.plain;
            found.append(shown);
        }
        start += part.text.size();
    }
    return found;
}

QString isolated(const QString& words)
{
    return Names::isolate(words);
}

QString systemRowWords(const QString& words)
{
    return Names::sanitizeDisplayText(words);
}

QString systemRowNameText(const QString& name, const QString& key, Names::Role role)
{
    // A row of before: no fallback label without the key it is made of.
    if (key.isEmpty()) {
        return Names::cleanIncomingName(name);
    }
    return Names::keptName(name, key, role);
}

QString systemRowName(const QString& name, const QString& key, Names::Role role)
{
    return isolated(systemRowNameText(name, key, role));
}

SystemRow fillSystemRow(const QString& pattern, const QVector<SystemRowArg>& args)
{
    SystemRow row;
    int from = 0;
    for (int i = 0; i + 1 < pattern.size(); ++i) {
        if (pattern.at(i) != QLatin1Char('%')) {
            continue;
        }
        const QChar digit = pattern.at(i + 1);
        if (digit < QLatin1Char('1') || digit > QLatin1Char('9')) {
            continue;
        }
        const int index = digit.unicode() - '1';
        if (index >= args.size()) {
            continue;
        }
        addWords(row, pattern.mid(from, i - from));
        const SystemRowArg& arg = args.at(index);
        if (arg.kind == SystemRowPart::Kind::Words) {
            addWords(row, arg.text);
        } else if (arg.kind == SystemRowPart::Kind::Name) {
            SystemRowPart part;
            part.kind = arg.kind;
            part.plain = systemRowNameText(arg.text, arg.key, arg.role);
            part.text = isolated(part.plain);
            part.key = arg.key;
            row.parts.append(part);
        } else {
            SystemRowPart part;
            part.kind = arg.kind;
            part.plain = systemRowWords(arg.text);
            part.text = isolated(part.plain);
            row.parts.append(part);
        }
        from = i + 2;
        i = from - 1;
    }
    addWords(row, pattern.mid(from));
    return row;
}

bool namesMember(SystemMessageType type)
{
    switch (type) {
    case SystemMessageType::userJoinedGroup:
    case SystemMessageType::userLeftGroup:
    case SystemMessageType::peerNameChanged:
    case SystemMessageType::titleChanged:
    case SystemMessageType::peerStateChange:
    // KHANDAQ (task 31): a change of the person's names them, one of ours keeps no key.
    case SystemMessageType::autoDeleteChanged:
    // KHANDAQ (task 46, GRP-31): the founder or the moderator who hid or showed the member list.
    case SystemMessageType::memberListChanged:
        return true;
    case SystemMessageType::fileSendFailed:
    case SystemMessageType::cleared:
    // A call keeps whether it was answered, or who called, in memberKeyArg, and shows no name
    // (Air::callEntryOf).
    case SystemMessageType::unexpectedCallEnd:
    case SystemMessageType::outgoingCall:
    case SystemMessageType::incomingCall:
    case SystemMessageType::callEnd:
    case SystemMessageType::messageSendFailed:
    case SystemMessageType::selfJoinedGroup:
    case SystemMessageType::selfLeftGroup:
        break;
    }
    return false;
}

QString systemRowKey(const SystemMessage& message)
{
    if (!namesMember(message.messageType)) {
        return QString();
    }
    const QString key = message.args[memberKeyArg].toUpper();
    return isKey(key) ? key : QString();
}

SystemMessage::Args withMemberKey(SystemMessage::Args args, const ToxPk& key)
{
    args[memberKeyArg] = key.isEmpty() ? QString() : key.toString();
    return args;
}

SystemRow systemRow(const SystemMessage& message)
{
    const QString key = systemRowKey(message);
    const SystemMessage::Args& args = message.args;
    QVector<SystemRowArg> filled;
    switch (message.messageType) {
    case SystemMessageType::userJoinedGroup:
    case SystemMessageType::userLeftGroup:
    case SystemMessageType::memberListChanged:
        filled = {name(args[0], key)};
        break;
    case SystemMessageType::peerNameChanged:
        // Both names are one member's: the one they had and the one they have.
        filled = {name(args[0], key), name(args[1], key)};
        break;
    case SystemMessageType::titleChanged:
        filled = {name(args[0], key), value(args[1])};
        break;
    case SystemMessageType::peerStateChange:
        // KHANDAQ (names, 01.12.2026): the row of a person names a contact (ChatForm).
        filled = {name(args[0], key, Names::Role::Contact), value(args[1])};
        break;
    // The name of a file is words someone chose, isolated as a title is (docs/NAMES.md §6.2).
    case SystemMessageType::fileSendFailed:
        filled = {value(args[0])};
        break;
    // The rows that name nobody read as they did.
    case SystemMessageType::outgoingCall:
    case SystemMessageType::incomingCall:
        filled = {words(args[0])};
        break;
    case SystemMessageType::unexpectedCallEnd:
    case SystemMessageType::callEnd:
        filled = {words(args[0]), words(args[1])};
        break;
    case SystemMessageType::cleared:
    case SystemMessageType::messageSendFailed:
    case SystemMessageType::selfJoinedGroup:
    case SystemMessageType::selfLeftGroup:
        break;
    case SystemMessageType::autoDeleteChanged: {
        // KHANDAQ (task 31, docs/AUTO-DELETE.md section 5.1, rule 8): the person's name in their
        // lines (a contact's), then the period, named in the language of now.
        const QString period = AirStrings::autoDeletePeriod(args[1].toLongLong());
        switch (AutoDelete::lineNamed(args[0])) {
        case AutoDelete::Line::TheirSet:
        case AutoDelete::Line::TheirOff:
        case AutoDelete::Line::TheirDefault:
            filled = {name(args[2], key, Names::Role::Contact), words(period)};
            break;
        case AutoDelete::Line::OurSet:
        case AutoDelete::Line::OurOff:
        case AutoDelete::Line::OurDefault:
        case AutoDelete::Line::OwnSet:
        case AutoDelete::Line::OwnOff:
        case AutoDelete::Line::OwnDefault:
        case AutoDelete::Line::None:
            filled = {words(period)};
            break;
        }
        break;
    }
    }
    return fillSystemRow(message.pattern(), filled);
}

} // namespace Air

QString SystemMessage::autoDeleteText() const
{
    return Air::systemRow(*this).text();
}

namespace Air {

} // namespace Air
