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

#include "airgroupmoderation.h"

#include <algorithm>

namespace Air {
namespace GroupModeration {

namespace {
// The fields of an entry (rule 18): kind, key, at, anchor kind, anchor.
constexpr int keyAt = 1;
constexpr int atAt = keyAt + keySize;
constexpr int anchorKindAt = atAt + 8;
constexpr int anchorAt = anchorKindAt + 1;
static_assert(anchorAt + keySize == entrySize, "an entry: kind, key, at, anchor kind and anchor");
static_assert(sizeof(magic) == static_cast<size_t>(magicSize), "magicSize counts magic");
static_assert(sizeof(proofPrefix) == static_cast<size_t>(proofPrefixSize),
              "proofPrefixSize counts proofPrefix");
static_assert(sizeof(digestLabel) == static_cast<size_t>(digestLabelSize + 1),
              "digestLabelSize counts digestLabel");

quint8 byteAt(const QByteArray& bytes, int at)
{
    return static_cast<quint8>(bytes.at(at));
}

void appendU64(QByteArray* out, quint64 value)
{
    for (int shift = 56; shift >= 0; shift -= 8) {
        out->append(static_cast<char>((value >> shift) & 0xFF));
    }
}

QString upperHex(const QByteArray& bytes)
{
    return QString::fromLatin1(bytes.toHex().toUpper());
}

/** The slot of a key's register or its purge in the store of 512 (rule 16). */
QString registerSlot(quint8 kind, const QString& keyHex)
{
    return (kind == kindPurge ? QStringLiteral("p:") : QStringLiteral("r:")) + keyHex.toUpper();
}

/** The slot of a key's deletion of one anchor in the store of 256 (rule 16). */
QString deletionSlot(const QString& keyHex, quint8 anchorKind, const QByteArray& anchor)
{
    return keyHex.toUpper() + QStringLiteral(":") + QString::number(anchorKind)
           + QStringLiteral(":") + upperHex(anchor.left(keySize));
}
} // namespace

QString outcomeName(Outcome outcome)
{
    switch (outcome) {
    case Outcome::Taken:
        return QStringLiteral("taken");
    case Outcome::Same:
        return QStringLiteral("same");
    case Outcome::Older:
        return QStringLiteral("older");
    case Outcome::Limit:
        return QStringLiteral("limit");
    case Outcome::Dropped:
        return QStringLiteral("dropped");
    case Outcome::PassedOver:
        return QStringLiteral("passedOver");
    }
    return QString();
}

QString reasonName(Reason reason)
{
    switch (reason) {
    case Reason::NotThisPacket:
        return QStringLiteral("notThisPacket");
    case Reason::Length:
        return QStringLiteral("length");
    case Reason::Count:
        return QStringLiteral("count");
    case Reason::Kind:
        return QStringLiteral("kind");
    case Reason::Key:
        return QStringLiteral("key");
    case Reason::Time:
        return QStringLiteral("time");
    case Reason::Anchor:
        return QStringLiteral("anchor");
    case Reason::Admin:
        return QStringLiteral("admin");
    case Reason::Role:
        return QStringLiteral("role");
    case Reason::Future:
        return QStringLiteral("future");
    case Reason::Self:
        return QStringLiteral("self");
    case Reason::Founder:
        return QStringLiteral("founder");
    case Reason::Moderator:
        return QStringLiteral("moderator");
    case Reason::None:
        break;
    }
    return QString();
}

QString keptOutName(KeptOut keptOut)
{
    switch (keptOut) {
    case KeptOut::Deletion:
        return QStringLiteral("deletion");
    case KeptOut::Purge:
        return QStringLiteral("purge");
    case KeptOut::Ban:
        return QStringLiteral("ban");
    case KeptOut::None:
        break;
    }
    return QString();
}

QString lineName(Line line)
{
    switch (line) {
    case Line::Removed:
        return QStringLiteral("removed");
    case Line::Banned:
        return QStringLiteral("banned");
    case Line::None:
        break;
    }
    return QString();
}

QString joinAgainName(JoinAgain joinAgain)
{
    switch (joinAgain) {
    case JoinAgain::Allowed:
        return QStringLiteral("allowed");
    case JoinAgain::Refused:
        return QStringLiteral("refused");
    case JoinAgain::None:
        break;
    }
    return QString();
}

QString boxName(Box box)
{
    switch (box) {
    case Box::Report:
        return QStringLiteral("report");
    case Box::DeleteAll:
        return QStringLiteral("deleteAll");
    case Box::Ban:
        return QStringLiteral("ban");
    case Box::MakeObserver:
        return QStringLiteral("makeObserver");
    }
    return QString();
}

QString itemName(Item item)
{
    switch (item) {
    case Item::Ban:
        return QStringLiteral("ban");
    case Item::Unban:
        return QStringLiteral("unban");
    case Item::MakeModerator:
        return QStringLiteral("makeModerator");
    case Item::MakeMember:
        return QStringLiteral("makeMember");
    case Item::None:
        break;
    }
    return QString();
}

QString sendName(Send send)
{
    switch (send) {
    case Send::AtJoin:
        return QStringLiteral("atJoin");
    case Send::BeforeRemoval:
        return QStringLiteral("beforeRemoval");
    }
    return QString();
}

QString resultName(quint8 value)
{
    switch (value) {
    case resultDone:
        return QStringLiteral("done");
    case resultNotInGroup:
        return QStringLiteral("notInGroup");
    case resultNotAllowed:
        return QStringLiteral("notAllowed");
    case resultAlready:
        return QStringLiteral("already");
    case resultNotAdmin:
        return QStringLiteral("notAdmin");
    case resultTooMany:
        return QStringLiteral("tooMany");
    default:
        break;
    }
    return QStringLiteral("refused");
}

bool isManager(Role role)
{
    return role == Role::Founder || role == Role::Moderator;
}

bool mayModerate(Role actor, Role target)
{
    // Not here yet: rule 1.
    Q_UNUSED(actor)
    Q_UNUSED(target)
    return false;
}

Entry::Entry() = default;

Entry Entry::of(quint8 kind, const QByteArray& key, quint64 at, quint8 anchorKind,
                const QByteArray& anchor)
{
    QByteArray bytes;
    bytes.reserve(entrySize);
    bytes.append(static_cast<char>(kind));
    bytes.append(key.left(keySize));
    bytes.append(QByteArray(keySize - qMin(keySize, key.size()), '\0'));
    appendU64(&bytes, at);
    bytes.append(static_cast<char>(anchorKind));
    bytes.append(anchor.left(keySize));
    bytes.append(QByteArray(keySize - qMin(keySize, anchor.size()), '\0'));
    return fromBytes(bytes);
}

Entry Entry::ban(const QByteArray& key, quint64 at)
{
    return of(kindBan, key, at, anchorNone, QByteArray(keySize, '\0'));
}

Entry Entry::unban(const QByteArray& key, quint64 at)
{
    return of(kindUnban, key, at, anchorNone, QByteArray(keySize, '\0'));
}

Entry Entry::purge(const QByteArray& key, quint64 at)
{
    return of(kindPurge, key, at, anchorNone, QByteArray(keySize, '\0'));
}

Entry Entry::deletionOfText(const QByteArray& key, quint64 at, quint32 textId)
{
    return of(kindDeletion, key, at, anchorText, textAnchor(textId));
}

Entry Entry::deletionOfFile(const QByteArray& key, quint64 at, const QByteArray& fileId)
{
    return of(kindDeletion, key, at, anchorFile, fileId);
}

Entry Entry::fromBytes(const QByteArray& bytes)
{
    Entry entry;
    if (bytes.size() == entrySize) {
        entry.raw = bytes;
    }
    return entry;
}

bool Entry::isNull() const
{
    return raw.isEmpty();
}

quint8 Entry::kind() const
{
    return isNull() ? 0 : byteAt(raw, 0);
}

QByteArray Entry::key() const
{
    return raw.mid(keyAt, isNull() ? 0 : keySize);
}

QString Entry::keyHex() const
{
    return upperHex(key());
}

quint64 Entry::at() const
{
    quint64 value = 0;
    for (int i = 0; !isNull() && i < 8; ++i) {
        value = (value << 8) | byteAt(raw, atAt + i);
    }
    return value;
}

quint8 Entry::anchorKind() const
{
    return isNull() ? 0 : byteAt(raw, anchorKindAt);
}

QByteArray Entry::anchor() const
{
    return raw.mid(anchorAt, isNull() ? 0 : keySize);
}

QString Entry::anchorHex() const
{
    return upperHex(anchor());
}

quint32 Entry::textId() const
{
    if (kind() != kindDeletion || anchorKind() != anchorText) {
        return 0;
    }
    quint32 value = 0;
    for (int i = 0; i < 4; ++i) {
        value = (value << 8) | byteAt(raw, anchorAt + i);
    }
    return value;
}

const QByteArray& Entry::bytes() const
{
    return raw;
}

QString Entry::hex() const
{
    return upperHex(raw);
}

bool Entry::isRegister() const
{
    return kind() == kindBan || kind() == kindUnban;
}

bool Entry::operator==(const Entry& other) const
{
    return raw == other.raw;
}

bool Entry::operator!=(const Entry& other) const
{
    return !(*this == other);
}

bool Entry::operator<(const Entry& other) const
{
    return compareBytes(raw, other.raw) < 0;
}

QByteArray textAnchor(quint32 textId)
{
    QByteArray anchor;
    anchor.reserve(keySize);
    for (int shift = 24; shift >= 0; shift -= 8) {
        anchor.append(static_cast<char>((textId >> shift) & 0xFF));
    }
    anchor.append(QByteArray(keySize - 4, '\0'));
    return anchor;
}

int compareBytes(const QByteArray& a, const QByteArray& b)
{
    const int n = qMin(a.size(), b.size());
    for (int i = 0; i < n; ++i) {
        const quint8 x = byteAt(a, i);
        const quint8 y = byteAt(b, i);
        if (x != y) {
            return x < y ? -1 : 1;
        }
    }
    if (a.size() == b.size()) {
        return 0;
    }
    return a.size() < b.size() ? -1 : 1;
}

bool EntryRead::ok() const
{
    return !entry.isNull();
}

EntryRead readEntry(const QByteArray& data, int offset)
{
    // Not here yet: rule 20.
    Q_UNUSED(data)
    Q_UNUSED(offset)
    return EntryRead();
}

bool isOurs(const QByteArray& packet)
{
    if (packet.size() < headSize) {
        return false;
    }
    for (int i = 0; i < magicSize; ++i) {
        if (byteAt(packet, i) != magic[i]) {
            return false;
        }
    }
    const quint8 id = byteAt(packet, magicSize + 1);
    return byteAt(packet, magicSize) == version && (id == pktEntries || id == pktState);
}

QByteArray entriesPacket(quint8 flags, const QVector<Entry>& entries)
{
    // Not here yet: rule 17.
    Q_UNUSED(flags)
    Q_UNUSED(entries)
    return QByteArray();
}

bool EntriesRead::dropped() const
{
    return reason != Reason::None;
}

EntriesRead readEntries(const QByteArray& packet)
{
    // Not here yet: rule 20.
    Q_UNUSED(packet)
    return EntriesRead();
}

QByteArray statePacket(quint8 kind, int count, const QByteArray& digest)
{
    // Not here yet: rule 21.
    Q_UNUSED(kind)
    Q_UNUSED(count)
    Q_UNUSED(digest)
    return QByteArray();
}

bool StateRead::dropped() const
{
    return reason != Reason::None;
}

StateRead readState(const QByteArray& packet)
{
    // Not here yet: rule 20.
    Q_UNUSED(packet)
    return StateRead();
}

bool isFounderPacket(const QByteArray& packet)
{
    if (packet.size() < proofPrefixSize + 1) {
        return false;
    }
    for (int i = 0; i < proofPrefixSize; ++i) {
        if (byteAt(packet, i) != proofPrefix[i]) {
            return false;
        }
    }
    const quint8 why = byteAt(packet, proofPrefixSize);
    return why == whyWord || why == whyRoleAsk || why == whyResult;
}

QByteArray wordPacket(const QByteArray& chatId, quint8 admin)
{
    // Not here yet: rule 57.
    Q_UNUSED(chatId)
    Q_UNUSED(admin)
    return QByteArray();
}

QByteArray roleAskPacket(const QByteArray& chatId, const QByteArray& member, quint8 role,
                         quint32 nonce)
{
    // Not here yet: rule 57.
    Q_UNUSED(chatId)
    Q_UNUSED(member)
    Q_UNUSED(role)
    Q_UNUSED(nonce)
    return QByteArray();
}

QByteArray resultPacket(quint32 nonce, quint8 result)
{
    // Not here yet: rule 57.
    Q_UNUSED(nonce)
    Q_UNUSED(result)
    return QByteArray();
}

bool ProofRead::dropped() const
{
    return reason != Reason::None;
}

QString ProofRead::result() const
{
    return resultName(value);
}

ProofRead readProof(const QByteArray& packet)
{
    // Not here yet: rule 58.
    Q_UNUSED(packet)
    return ProofRead();
}

bool newer(const Entry& entry, const Entry& held)
{
    // Not here yet: rule 12.
    Q_UNUSED(entry)
    Q_UNUSED(held)
    return false;
}

bool goesBefore(const Entry& a, const Entry& b)
{
    // Not here yet: rule 16.
    Q_UNUSED(a)
    Q_UNUSED(b)
    return false;
}

QByteArray digest(const QVector<Entry>& entries)
{
    // Not here yet: rule 19.
    Q_UNUSED(entries)
    return QByteArray();
}

bool Offer::taken() const
{
    return outcome == Outcome::Taken;
}

Store::Store()
    : Store(limitRegisters, limitDeletions)
{}

Store::Store(int registers, int deletions)
    : registersLimit(registers)
    , deletionsLimit(deletions)
{}

Offer Store::offer(const Entry& entry)
{
    // Not here yet: rules 12 and 16.
    Q_UNUSED(entry)
    Q_UNUSED(registersLimit)
    Q_UNUSED(deletionsLimit)
    return Offer();
}

QVector<Entry> Store::entries() const
{
    // Not here yet: rule 19.
    return QVector<Entry>();
}

int Store::count() const
{
    return registersHeld.size() + deletionsHeld.size();
}

QByteArray Store::digest() const
{
    return GroupModeration::digest(entries());
}

Entry Store::registerFor(const QString& keyHex) const
{
    return registersHeld.value(registerSlot(kindBan, keyHex));
}

Entry Store::purgeFor(const QString& keyHex) const
{
    return registersHeld.value(registerSlot(kindPurge, keyHex));
}

Entry Store::deletionFor(const QString& keyHex, quint8 anchorKind, const QByteArray& anchor) const
{
    return deletionsHeld.value(deletionSlot(keyHex, anchorKind, anchor));
}

bool Store::banned(const QString& keyHex) const
{
    return registerFor(keyHex).kind() == kindBan;
}

QVector<Entry> Store::bans() const
{
    QVector<Entry> out;
    for (const Entry& held : registersHeld) {
        if (held.kind() == kindBan) {
            out.append(held);
        }
    }
    std::sort(out.begin(), out.end(), [](const Entry& a, const Entry& b) {
        return a.at() != b.at() ? a.at() > b.at() : a.keyHex() < b.keyHex();
    });
    return out;
}

QVector<Entry> Store::about(const QString& keyHex) const
{
    const QString key = keyHex.toUpper();
    QVector<Entry> out;
    const Entry purge = purgeFor(key);
    if (!purge.isNull()) {
        out.append(purge);
    }
    for (const Entry& held : deletionsHeld) {
        if (held.keyHex() == key) {
            out.append(held);
        }
    }
    return out;
}

bool Taken::taken() const
{
    return outcome == Outcome::Taken;
}

Taken take(Role senderRole, const QString& senderKey, Role targetRole, const QByteArray& data,
           int offset, quint64 nowS, Store* store)
{
    // Not here yet: rule 14.
    Q_UNUSED(senderRole)
    Q_UNUSED(senderKey)
    Q_UNUSED(targetRole)
    Q_UNUSED(data)
    Q_UNUSED(offset)
    Q_UNUSED(nowS)
    Q_UNUSED(store)
    return Taken();
}

quint64 writeAt(quint8 kind, quint64 heldAt, quint64 nowS)
{
    // Not here yet: rule 13.
    Q_UNUSED(kind)
    Q_UNUSED(heldAt)
    Q_UNUSED(nowS)
    return 0;
}

bool purgeTakes(const QString& purgeKey, quint64 at, bool moment, const QString& author,
                quint64 timeS)
{
    // Not here yet: rule 31.
    Q_UNUSED(purgeKey)
    Q_UNUSED(at)
    Q_UNUSED(moment)
    Q_UNUSED(author)
    Q_UNUSED(timeS)
    return false;
}

Admit admits(const Store& store, const QString& author, quint8 anchorKind, const QByteArray& anchor,
             Way way, What what, quint64 timeS, quint64 nowS)
{
    // Not here yet: rules 32, 36 and 37.
    Q_UNUSED(store)
    Q_UNUSED(author)
    Q_UNUSED(anchorKind)
    Q_UNUSED(anchor)
    Q_UNUSED(way)
    Q_UNUSED(what)
    Q_UNUSED(timeS)
    Q_UNUSED(nowS)
    return Admit();
}

bool sendsState(Role ourRole, int held, Role peerRole)
{
    // Not here yet: rule 24.
    Q_UNUSED(ourRole)
    Q_UNUSED(held)
    Q_UNUSED(peerRole)
    return false;
}

qint64 stateDelayMs(qint64 drawMs)
{
    return joinDelaySeconds * 1000 + qBound<qint64>(0, drawMs, joinJitterSeconds * 1000);
}

void Asks::joined()
{
    // Not here yet: rule 25.
}

void Asks::stateCame(const QString& peer, Role role, const QString& theirs)
{
    // Not here yet: rule 25.
    Q_UNUSED(peer)
    Q_UNUSED(role)
    Q_UNUSED(theirs)
}

QString Asks::next(const QString& current)
{
    // Not here yet: rule 25.
    Q_UNUSED(current)
    Q_UNUSED(queue)
    Q_UNUSED(left)
    return QString();
}

void Asks::ended(const QString& peer)
{
    // Not here yet: rule 25.
    Q_UNUSED(peer)
}

QString Asks::waiting() const
{
    return waitingPeer;
}

QVector<QByteArray> answerPackets(const QVector<Entry>& held)
{
    // Not here yet: rule 27.
    Q_UNUSED(held)
    return QVector<QByteArray>();
}

AnswerPace::AnswerPace(bool communityFounder)
    : limit(communityFounder ? founderAnswersPerMinute : answersPerMinute)
{}

bool AnswerPace::answer(Role ourRole, const QString& peer, qint64 nowMs, bool same)
{
    // Not here yet: rule 27.
    Q_UNUSED(ourRole)
    Q_UNUSED(peer)
    Q_UNUSED(nowMs)
    Q_UNUSED(same)
    Q_UNUSED(limit)
    Q_UNUSED(answered)
    return false;
}

qint64 BanJoin::removeDelayMs(qint64 drawMs) const
{
    return afterSeconds * 1000 + qBound<qint64>(0, drawMs, jitterSeconds * 1000);
}

BanJoin banJoin(Role ourRole, bool banned, Role peerRole)
{
    // Not here yet: rule 28.
    Q_UNUSED(ourRole)
    Q_UNUSED(banned)
    Q_UNUSED(peerRole)
    return BanJoin();
}

SelfOutcome selfOutcome(bool ourKey, bool kick, Role senderRole, Role ourRole, bool deleted)
{
    // Not here yet: rules 39 to 41.
    Q_UNUSED(ourKey)
    Q_UNUSED(kick)
    Q_UNUSED(senderRole)
    Q_UNUSED(ourRole)
    Q_UNUSED(deleted)
    return SelfOutcome();
}

bool refusesJoin(Line line)
{
    // Not here yet: rule 40.
    Q_UNUSED(line)
    return false;
}

SheetMessage SheetMessage::ours(bool canBeNamed)
{
    SheetMessage message;
    message.named = canBeNamed;
    return message;
}

Sheet sheet(bool connected, Role ourRole, const QVector<SheetMessage>& messages)
{
    // Not here yet: rules 6 to 10.
    Q_UNUSED(connected)
    Q_UNUSED(ourRole)
    Q_UNUSED(messages)
    return Sheet();
}

Item menu(bool self, bool banned, bool connected, bool keyKnown, Role ourRole, Role targetRole)
{
    // Not here yet: rule 43.
    Q_UNUSED(self)
    Q_UNUSED(banned)
    Q_UNUSED(connected)
    Q_UNUSED(keyKnown)
    Q_UNUSED(ourRole)
    Q_UNUSED(targetRole)
    return Item::None;
}

int banListRow(Role ourRole, int banned)
{
    // Not here yet: rules 44 and 45.
    Q_UNUSED(ourRole)
    Q_UNUSED(banned)
    return 0;
}

Item founderItem(bool admin, bool checked, Role ourRole, bool self, bool listed, Role targetRole)
{
    // Not here yet: rule 52.
    Q_UNUSED(admin)
    Q_UNUSED(checked)
    Q_UNUSED(ourRole)
    Q_UNUSED(self)
    Q_UNUSED(listed)
    Q_UNUSED(targetRole)
    return Item::None;
}

} // namespace GroupModeration
} // namespace Air
