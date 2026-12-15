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

#include "airmemberproof.h"

#include <QCryptographicHash>

namespace Air {
namespace MemberProof {

namespace {
constexpr char magic1 = 'K';
constexpr char magic2 = 'Q';
constexpr char packetVersion = 0x01;
constexpr int whyAt = 4;
constexpr int subjectAt = whyAt + 1;
const char subjectPrefix[] = "KQ member proof 1";

bool isProofWhy(uint8_t why)
{
    return why == static_cast<uint8_t>(Why::Question) || why == static_cast<uint8_t>(Why::Yes)
           || why == static_cast<uint8_t>(Why::No);
}
} // namespace

QByteArray subject(const QByteArray& chatId, const QByteArray& memberKey)
{
    if (chatId.size() != subjectSize || memberKey.size() != subjectSize) {
        return QByteArray();
    }
    QCryptographicHash hash(QCryptographicHash::Sha256);
    hash.addData(subjectPrefix, static_cast<int>(sizeof(subjectPrefix) - 1));
    hash.addData(chatId);
    hash.addData(memberKey);
    return hash.result();
}

QByteArray packet(Why why, const QByteArray& subject)
{
    if (subject.size() != subjectSize) {
        return QByteArray();
    }
    QByteArray bytes;
    bytes.reserve(static_cast<int>(packetSize));
    bytes.append(static_cast<char>(packetId));
    bytes.append(magic1);
    bytes.append(magic2);
    bytes.append(packetVersion);
    bytes.append(static_cast<char>(why));
    bytes.append(subject);
    return bytes;
}

bool read(const QByteArray& packet, Why* why, QByteArray* subject)
{
    if (packet.size() != static_cast<int>(packetSize)
        || static_cast<uint8_t>(packet.at(0)) != packetId || packet.at(1) != magic1
        || packet.at(2) != magic2 || packet.at(3) != packetVersion
        || !isProofWhy(static_cast<uint8_t>(packet.at(whyAt)))) {
        return false;
    }
    if (why) {
        *why = static_cast<Why>(static_cast<uint8_t>(packet.at(whyAt)));
    }
    if (subject) {
        *subject = packet.mid(subjectAt, subjectSize);
    }
    return true;
}

bool answersYes(const QByteArray& subjectAsked, const QVector<HeldGroup>& groups)
{
    if (subjectAsked.size() != subjectSize) {
        return false;
    }
    for (const HeldGroup& group : groups) {
        for (const QByteArray& key : group.ownKeys) {
            if (subject(group.chatId, key) == subjectAsked) {
                return true;
            }
        }
    }
    return false;
}

ClaimActions onClaim(Event event, bool contact, bool linked, bool offerMatches,
                     bool claimWithoutId)
{
    ClaimActions out;
    switch (event) {
    case Event::Offer:
        if (!contact) {
            out.card = true;
        } else if (linked) {
            out.acceptNow = true;
            out.keepId = true;
        } else {
            out.claim = true;
            out.acceptWaits = true;
            out.ask = true;
        }
        break;
    case Event::CardAccept:
        out.acceptNow = true;
        if (linked) {
            out.keepId = true;
        } else {
            out.claim = true;
            out.ask = true;
            out.request = !contact;
            out.madeByExchange = !contact;
        }
        break;
    case Event::Accept:
        if (!offerMatches) {
            out.fillId = claimWithoutId;
        } else if (!contact) {
            // The offer waits for their own request with its nonce: an accept adds nobody.
        } else if (linked) {
            out.takeOffer = true;
            out.keepId = true;
        } else {
            out.takeOffer = true;
            out.claim = true;
            out.ask = true;
        }
        break;
    case Event::Request:
        if (offerMatches) {
            out.takeOffer = true;
            out.addContact = true;
            out.claim = true;
            out.madeByExchange = true;
            out.ask = true;
        } else {
            out.plainRequest = true;
        }
        break;
    }
    return out;
}

AnswerActions onAnswer(bool yes, bool acceptWaits, bool memberOnline, bool madeByExchange,
                       bool otherLinks, bool idKnown)
{
    AnswerActions out;
    out.link = yes;
    out.keepId = yes && idKnown;
    out.acceptNow = yes && acceptWaits && memberOnline;
    out.acceptStillWaits = yes && acceptWaits && !memberOnline;
    out.drop = !yes;
    out.removeContact = !yes && madeByExchange && !otherLinks;
    out.quiet = !yes;
    return out;
}

bool mayAsk(bool online, bool askedThisConnection, bool linked)
{
    return online && !askedThisConnection && !linked;
}

bool keptOnArrival(qint64 deniedMsAgo)
{
    return deniedMsAgo < 0 || deniedMsAgo >= quietMs;
}

bool keptLine(bool exists, bool confirmed, qint64 sinceMs)
{
    return exists && !confirmed && sinceMs == 0;
}

Reoffer reoffer(bool linked, bool contact, const QString& keptSelfKey, const QString& selfKeyNow)
{
    Reoffer out;
    if (!linked || !contact) {
        out.keptSelfKeyAfter = keptSelfKey;
        return out;
    }
    out.goes = !keptSelfKey.isEmpty() && keptSelfKey.compare(selfKeyNow, Qt::CaseInsensitive) != 0;
    out.keptSelfKeyAfter = selfKeyNow.toUpper();
    return out;
}

bool AnswerGate::admit(const QString& contact, qint64 nowMs)
{
    QVector<qint64>& times = answered[contact];
    QVector<qint64> recent;
    recent.reserve(times.size());
    for (const qint64 at : times) {
        if (nowMs - at < answerWindowMs) {
            recent.append(at);
        }
    }
    times = recent;
    if (times.size() >= answerLimit) {
        return false;
    }
    times.append(nowMs);
    if (answered.size() > contactLimit) {
        // The oldest windows are over long since: start again rather than grow.
        const QVector<qint64> kept = times;
        answered.clear();
        answered.insert(contact, kept);
    }
    return true;
}

} // namespace MemberProof
} // namespace Air
