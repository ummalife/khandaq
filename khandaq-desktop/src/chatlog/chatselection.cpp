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

#include "chatselection.h"

#include <QStringList>

#include <algorithm>

ChatSelection::ChatSelection(QObject* parent)
    : QObject(parent)
{
}

bool ChatSelection::isActive() const
{
    return active;
}

void ChatSelection::start(ChatLogIdx idx)
{
    const bool added = chosen.insert(idx).second;
    if (active && !added) {
        return;
    }
    active = true;
    emit changed();
}

void ChatSelection::toggle(ChatLogIdx idx)
{
    if (!active) {
        start(idx);
        return;
    }
    if (chosen.erase(idx) == 0) {
        chosen.insert(idx);
    } else if (chosen.empty()) {
        end();
        return;
    }
    emit changed();
}

void ChatSelection::forget(ChatLogIdx idx)
{
    if (chosen.erase(idx) == 0) {
        return;
    }
    if (chosen.empty()) {
        end();
        return;
    }
    emit changed();
}

void ChatSelection::end()
{
    if (!active && chosen.empty()) {
        return;
    }
    active = false;
    chosen.clear();
    emit changed();
}

bool ChatSelection::contains(ChatLogIdx idx) const
{
    return chosen.count(idx) != 0;
}

int ChatSelection::count() const
{
    return static_cast<int>(chosen.size());
}

std::vector<ChatLogIdx> ChatSelection::inOrder() const
{
    return std::vector<ChatLogIdx>(chosen.begin(), chosen.end());
}

std::vector<ChatLogIdx>
ChatSelection::inOrder(const std::function<bool(ChatLogIdx, ChatLogIdx)>& standsBefore) const
{
    std::vector<ChatLogIdx> ordered = inOrder();
    std::stable_sort(ordered.begin(), ordered.end(), standsBefore);
    return ordered;
}

ChatSelection::Offer ChatSelection::offerFor(const QVector<Air::MessageFacts>& chosenFacts)
{
    Offer offer;
    if (chosenFacts.isEmpty()) {
        return offer;
    }
    const auto offers = [](const Air::MessageFacts& facts, Air::MessageAction action) {
        return Air::messageActions(facts).contains(action);
    };
    offer.forward = std::all_of(chosenFacts.begin(), chosenFacts.end(),
                                [&offers](const Air::MessageFacts& facts) {
                                    return offers(facts, Air::MessageAction::Forward);
                                });
    offer.remove = std::all_of(chosenFacts.begin(), chosenFacts.end(),
                               [&offers](const Air::MessageFacts& facts) {
                                   return offers(facts, Air::MessageAction::Delete);
                               });
    offer.copy = std::any_of(chosenFacts.begin(), chosenFacts.end(),
                             [&offers](const Air::MessageFacts& facts) {
                                 return offers(facts, Air::MessageAction::CopyText);
                             });
    return offer;
}

QString ChatSelection::copiedText(const QStringList& words)
{
    QStringList kept;
    for (const QString& one : words) {
        if (!one.trimmed().isEmpty()) {
            kept.append(one);
        }
    }
    return kept.join(QStringLiteral("\n\n"));
}
