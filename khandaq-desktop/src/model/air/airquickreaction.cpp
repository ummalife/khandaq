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

#include "airquickreaction.h"

#include "src/model/air/airmessagemarks.h"
#include "src/persistence/emojirules.h"
#include "src/persistence/smileypack.h"

#include <QPair>
#include <QVector>

namespace Air {
namespace QuickReaction {

QString off()
{
    return QStringLiteral("off");
}

QString thumbsUp()
{
    return QStringLiteral("\U0001F44D");
}

QString every()
{
    return QStringLiteral("every");
}

QString value(const QString& kept, bool hideLiving)
{
    if (kept == off()) {
        return QString();
    }
    return isOne(kept, hideLiving) ? kept : thumbsUp();
}

bool isOne(const QString& emoji, bool hideLiving)
{
    if (!carried(emoji)) {
        return false;
    }
    // One unit that covers the whole text: words, a space before an emoji, two emoji are none.
    const QVector<uint> points = emoji.toUcs4();
    const QVector<QPair<int, int>> units = EmojiRules::units(points);
    return units.size() == 1 && units.at(0).first == 0 && units.at(0).second == points.size()
           && EmojiRules::offered(emoji, hideLiving);
}

bool carried(const QString& emoji)
{
    return !emoji.isEmpty() && emoji.toUtf8().size() <= Air::maxEmojiBytes;
}

QStringList choices(bool hideLiving)
{
    QStringList out = Air::quickReactions(hideLiving);
    out << every() << off();
    return out;
}

QStringList everyReaction(const QList<QStringList>& sets, bool hideLiving)
{
    QStringList emoji;
    for (const QStringList& set : sets) {
        if (!SmileyPack::isOfferedInPicker(set, hideLiving)) {
            continue;
        }
        for (const QString& item : set) {
            if (EmojiRules::unitsOf(item) == QStringList{item}) {
                if (carried(item)) {
                    emoji.append(item);
                }
                break;
            }
        }
    }
    return emoji;
}

bool takes(const Line& line)
{
    if (line.choosing || line.kind != Line::Kind::Message) {
        return false;
    }
    switch (line.chat) {
    case Line::Chat::Saved:
        return true;
    case Line::Chat::Person:
        return line.hasId;
    case Line::Chat::Group:
        return line.role == Line::Role::Member && !line.groupPrivate && line.hasId;
    }
    return false;
}

Part partNamed(const QString& name)
{
    static const struct
    {
        const char* name;
        Part part;
    } named[] = {
        {"words", Part::Words},       {"meta", Part::Meta},         {"largeEmoji", Part::LargeEmoji},
        {"link", Part::Link},         {"mention", Part::Mention},   {"name", Part::Name},
        {"quote", Part::Quote},       {"edited", Part::Edited},     {"readMore", Part::ReadMore},
        {"chip", Part::Chip},         {"button", Part::Button},     {"picture", Part::Picture},
        {"circle", Part::Circle},     {"location", Part::Location}, {"fileRow", Part::FileRow},
    };
    for (const auto& each : named) {
        if (name == QLatin1String(each.name)) {
            return each.part;
        }
    }
    return Part::None;
}

bool reacts(Part part, bool active)
{
    if (!active) {
        return false;
    }
    switch (part) {
    case Part::Words:
    case Part::Meta:
    case Part::LargeEmoji:
        return true;
    case Part::None:
    case Part::Link:
    case Part::Mention:
    case Part::Name:
    case Part::Quote:
    case Part::Edited:
    case Part::ReadMore:
    case Part::Chip:
    case Part::Button:
    case Part::Picture:
    case Part::Circle:
    case Part::Location:
    case Part::FileRow:
        break;
    }
    return false;
}

} // namespace QuickReaction
} // namespace Air
