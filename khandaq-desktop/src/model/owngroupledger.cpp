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

#include "owngroupledger.h"

#include "src/core/core.h"
#include "src/core/groupid.h"
#include "src/model/air/airlocalstore.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airownsent.h"
#include "src/persistence/history.h"
#include "src/persistence/settings.h"
#include "src/widget/form/chatform.h"

#include <QDebug>
#include <QVector>

OwnGroupLedger::OwnGroupLedger(Core& core, History* history_, const Settings& settings_,
                               Air::EntryMarksStore* entryStore_, QObject* parent)
    : QObject(parent)
    , history(history_)
    , settings(settings_)
    , entryStore(entryStore_)
    , self(core.getSelfPublicKey())
{
    // Queued: Core notes a key under its lock, on its thread or on this one.
    connect(&core, &Core::ownGroupKeyNoted, this, &OwnGroupLedger::keep, Qt::QueuedConnection);
    if (!keepsHistory()) {
        return;
    }
    const QHash<QByteArray, QVector<QByteArray>> kept = history->ownGroupKeys();
    const QHash<QByteArray, QVector<QByteArray>> notKept = core.restoreOwnGroupKeys(kept);
    for (auto group = notKept.constBegin(); group != notKept.constEnd(); ++group) {
        bool first = !kept.contains(group.key());
        for (const QByteArray& key : group.value()) {
            keep(group.key(), ToxPk(key), first);
            first = false;
        }
    }
}

void OwnGroupLedger::keep(const QByteArray& chatId, const ToxPk& key, bool firstOfGroup)
{
    if (!keepsHistory()) {
        return;
    }
    if (firstOfGroup) {
        fill(chatId, key);
        return;
    }
    history->noteOwnGroupKey(chatId, key);
}

void OwnGroupLedger::fill(const QByteArray& chatId, const ToxPk& key)
{
    QVector<Air::OwnSentText> entries;
    const GroupId groupId(chatId);
    const QString chatKey = groupId.toString();
    const QString selfKey = self.toString();
    // The entry store keeps the ids of the newest texts only: older ones have none to go by.
    const QVector<History::KeptText> texts =
        entryStore ? history->textsOf(groupId, self, Air::LocalStore::wireLimit)
                   : QVector<History::KeptText>();
    // The oldest first, as they went.
    for (auto text = texts.crbegin(); text != texts.crend(); ++text) {
        const QString entryKey =
            Air::textEntryKey(chatKey, selfKey, text->time.toMSecsSinceEpoch());
        if (!entryStore->privateEntry(entryKey).isNull()) {
            continue;
        }
        const quint32 messageId = Air::groupMessageIdOf(entryStore->wireId(entryKey));
        if (messageId == 0) {
            continue;
        }
        // An action went without its prefix (Core::sendGroupAction).
        QString words = text->text;
        if (words.startsWith(ChatForm::ACTION_PREFIX, Qt::CaseInsensitive)) {
            words.remove(0, ChatForm::ACTION_PREFIX.size());
        }
        const Air::OwnSentText entry =
            Air::ownSentText(chatId, messageId, key.getByteArray(), words.toUtf8(),
                             text->time.toSecsSinceEpoch());
        if (entry.isValid()) {
            entries.append(entry);
        }
    }
    qDebug() << "The ledger of what we sent takes" << entries.size()
             << "of our texts the history keeps in a group, once";
    history->fillOwnSentTexts(chatId, entries, key);
}

bool OwnGroupLedger::keepsHistory() const
{
    return history != nullptr && settings.getEnableLogging();
}
