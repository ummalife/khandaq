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

#include <QByteArray>
#include <QHash>
#include <QVector>

namespace Air {

/**
 * KHANDAQ (inbox #74): NGC gives us a new key pair at every join of a group. After a leave and a
 * rejoin the members hand the group's history back, and our own old texts with it, under the key
 * we had when we sent them. Every member saw that key, and nothing of the history is signed by its
 * author (K-01), so the key alone never makes a row ours: what only this device has proves it, the
 * ledger of what it sent (OwnSentText), together with the keys it had in each group
 * (OwnGroupKeys). The same rules as Android (OwnSentLedger, OwnGroupKeys) and iOS.
 */

/** D1: the keys kept for a group, the newest ones. */
constexpr int ownGroupKeysLimit = 32;
/** D2: the entries kept for a group, the newest ones. */
constexpr int ownSentTextsPerGroup = 2000;
/** D2: the groups with entries; a new one past it drops the group written to least recently. */
constexpr int ownSentGroupsLimit = 300;

/**
 * D2: an entry of the ledger of the texts we sent: one per text toxcore took, a part of a long text
 * each, kept with the profile through a leave and a deletion of the chat. Its hash only, never its
 * words.
 */
struct OwnSentText
{
    /** The chat id of the group, 32 bytes: it stays while the group number changes. */
    QByteArray chatId;
    /** The id toxcore gave the text, which the members relay it with. */
    quint32 messageId = 0;
    /** Our key in the group when it went, 32 bytes. */
    QByteArray author;
    /** The SHA-256 of the exact UTF-8 bytes that went (a reply header and mentions included). */
    QByteArray sha256;
    /** When toxcore took it, in seconds since 1970. */
    qint64 sentSecs = 0;

    /** A chat id and a key of 32 bytes, an id, and a hash of 32 bytes. */
    bool isValid() const;
    bool operator==(const OwnSentText& other) const;
};

/** A chat id or a key in a group: 32 bytes, not all of them zeros. */
bool isGroupIdBytes(const QByteArray& bytes);

/**
 * The id toxcore gave a text of a group, from the 4 bytes big-endian that hold it
 * (Air::groupWireId); 0 for bytes of another length.
 */
quint32 groupMessageIdOf(const QByteArray& wireId);

/** The SHA-256 of the bytes, as the ledger keeps it. */
QByteArray ownSentHash(const QByteArray& utf8);

/**
 * The entry for a text toxcore took with messageId, its bytes as they went (utf8), with our key in
 * the group then; one that is not valid when any of them is missing.
 */
OwnSentText ownSentText(const QByteArray& chatId, quint32 messageId, const QByteArray& author,
                        const QByteArray& utf8, qint64 sentSecs);

/**
 * The time a text of ours the ledger proves has in the conversation, in milliseconds since 1970:
 * the second the ledger has, and the last three digits of its id as the milliseconds, as a relayed
 * text has (syncedTextTimeMs), so the parts of a long text keep entries of their own.
 */
qint64 ownSentTimeMs(const OwnSentText& entry);

/** What a text relayed under one of our keys is (classifyRelayedText). */
enum class RelayedText
{
    /** None of the ledger's business: a member's text, as it always was (B5, B6). */
    NotOurs,
    /** One of our own old texts, as the ledger proves it (B2). */
    Ours,
    /** Under a key we had, with nothing to prove it ours: nobody's, as K-01 keeps it (B3). */
    Unproved,
};

/**
 * Spec B2 and B3: a text is ours when all four hold:
 * - it was relayed to us (relayed), by the history sync, never as a member's live message;
 * - its author is one of the keys we had in the group before the one we have now (previousOwnKey);
 * - the ledger holds this message id of this group under this very key (entry; null for none);
 * - the SHA-256 of its exact bytes (utf8) is the one the ledger holds.
 * When the first two hold and either of the others does not, it is nobody's: never ours (K-01),
 * never a member's. When either of the first two does not hold, it is not the ledger's business.
 */
RelayedText classifyRelayedText(bool relayed, bool previousOwnKey, const OwnSentText* entry,
                                const QByteArray& chatId, quint32 messageId,
                                const QByteArray& author, const QByteArray& utf8);

/**
 * D1: the keys we have had in each group, by its chat id, the oldest first, at most
 * ownGroupKeysLimit each. Core holds it under its lock while it runs; the history database keeps
 * it with the profile (History::noteOwnGroupKey), through a leave and a deletion of the chat.
 */
class OwnGroupKeys
{
public:
    /** What note did. */
    enum class Noted
    {
        /** Known already, or not a chat id and a key of 32 bytes. */
        Nothing,
        /** A key new to a group we had keys of already. */
        Key,
        /** The first key of a group: none was kept for it. */
        FirstOfGroup,
    };

    /** Keeps key as the newest of the group's; past the limit its oldest goes. */
    Noted note(const QByteArray& chatId, const QByteArray& key);
    /**
     * Takes what the history kept at a start (History::ownGroupKeys), the oldest first, as older
     * than what was noted before it. Returns the keys noted before that kept does not have, by
     * group, the oldest first: those the history is still to keep.
     */
    QHash<QByteArray, QVector<QByteArray>>
    restore(const QHash<QByteArray, QVector<QByteArray>>& kept);
    /** Whether key is one we have had in the group, the one we have now included. */
    bool isOwn(const QByteArray& chatId, const QByteArray& key) const;
    /** Whether key is one we had in the group before current, the one we have now. */
    bool isPrevious(const QByteArray& chatId, const QByteArray& key,
                    const QByteArray& current) const;
    /** The keys we had in the group before current, the oldest first. */
    QVector<QByteArray> previous(const QByteArray& chatId, const QByteArray& current) const;

private:
    QHash<QByteArray, QVector<QByteArray>> keys;
};

} // namespace Air
