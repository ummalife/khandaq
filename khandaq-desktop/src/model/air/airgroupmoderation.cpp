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

#include <QCryptographicHash>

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

/** The bytes, cut or filled with zeros to so many. */
QByteArray fixed(const QByteArray& bytes, int size)
{
    QByteArray out = bytes.left(size);
    if (out.size() < size) {
        out.append(QByteArray(size - out.size(), '\0'));
    }
    return out;
}

void appendU32(QByteArray* out, quint32 value)
{
    for (int shift = 24; shift >= 0; shift -= 8) {
        out->append(static_cast<char>((value >> shift) & 0xFF));
    }
}

quint32 u32At(const QByteArray& bytes, int at)
{
    quint32 value = 0;
    for (int i = 0; i < 4; ++i) {
        value = (value << 8) | byteAt(bytes, at + i);
    }
    return value;
}

/** The magic, the version and the id of a packet of this contract (rule 17). */
QByteArray packetHead(quint8 id)
{
    QByteArray out(reinterpret_cast<const char*>(magic), magicSize);
    out.append(static_cast<char>(version));
    out.append(static_cast<char>(id));
    return out;
}

/** The prefix of the founder's packet 162 and why (section 10.4). */
QByteArray proofHead(quint8 why)
{
    QByteArray out(reinterpret_cast<const char*>(proofPrefix), proofPrefixSize);
    out.append(static_cast<char>(why));
    return out;
}

bool isPacket(const QByteArray& packet, quint8 id)
{
    return isOurs(packet) && byteAt(packet, magicSize + 1) == id;
}

bool isZero(const QByteArray& bytes)
{
    for (int i = 0; i < bytes.size(); ++i) {
        if (bytes.at(i) != '\0') {
            return false;
        }
    }
    return true;
}

/** The slot of an entry in its store: its key's register or purge, or its key's anchor. */
QString slotOf(const Entry& entry)
{
    if (entry.kind() == kindDeletion) {
        return deletionSlot(entry.keyHex(), entry.anchorKind(), entry.anchor());
    }
    return registerSlot(entry.kind(), entry.keyHex());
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
    if (actor == Role::Founder) {
        return target != Role::Founder;
    }
    if (actor == Role::Moderator) {
        return target == Role::Member || target == Role::Observer;
    }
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
    // Bytes past the data read as zeros, which no check lets through.
    const Entry e = Entry::fromBytes(fixed(offset >= 0 ? data.mid(offset, entrySize) : QByteArray(),
                                           entrySize));
    EntryRead out;
    const quint8 kind = e.kind();
    if (kind < kindBan || kind > kindDeletion) {
        out.reason = Reason::Kind;
        return out;
    }
    if (isZero(e.key())) {
        out.reason = Reason::Key;
        return out;
    }
    if (e.at() == 0) {
        out.reason = Reason::Time;
        return out;
    }
    const QByteArray anchor = e.anchor();
    bool good = false;
    if (kind != kindDeletion) {
        good = e.anchorKind() == anchorNone && isZero(anchor);
    } else if (e.anchorKind() == anchorText) {
        good = !isZero(anchor.left(4)) && isZero(anchor.mid(4));
    } else if (e.anchorKind() == anchorFile) {
        good = !isZero(anchor);
    }
    if (!good) {
        out.reason = Reason::Anchor;
        return out;
    }
    out.entry = e;
    return out;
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
    if (entries.size() > entriesPerPacket) {
        return QByteArray();
    }
    QByteArray out = packetHead(pktEntries);
    out.reserve(entriesHeadSize + entrySize * entries.size());
    out.append(static_cast<char>(flags));
    out.append(static_cast<char>(entries.size()));
    for (const Entry& entry : entries) {
        out.append(fixed(entry.bytes(), entrySize));
    }
    return out;
}

bool EntriesRead::dropped() const
{
    return reason != Reason::None;
}

EntriesRead readEntries(const QByteArray& packet)
{
    EntriesRead out;
    if (!isPacket(packet, pktEntries)) {
        out.reason = Reason::NotThisPacket;
        return out;
    }
    if (packet.size() < entriesHeadSize) {
        out.reason = Reason::Length;
        return out;
    }
    const quint8 flags = byteAt(packet, headSize);
    const int count = byteAt(packet, headSize + 1);
    if (count > entriesPerPacket) {
        out.reason = Reason::Count;
        return out;
    }
    if (packet.size() != entriesHeadSize + entrySize * count) {
        out.reason = Reason::Length;
        return out;
    }
    out.change = (flags & flagChange) != 0;
    out.last = (flags & flagLast) != 0;
    out.entries.reserve(count);
    for (int i = 0; i < count; ++i) {
        out.entries.append(readEntry(packet, entriesHeadSize + entrySize * i));
    }
    return out;
}

QByteArray statePacket(quint8 kind, int count, const QByteArray& digest)
{
    QByteArray out = packetHead(pktState);
    out.append(static_cast<char>(kind));
    out.append(static_cast<char>((count >> 8) & 0xFF));
    out.append(static_cast<char>(count & 0xFF));
    out.append(fixed(digest, keySize));
    return out;
}

bool StateRead::dropped() const
{
    return reason != Reason::None;
}

StateRead readState(const QByteArray& packet)
{
    StateRead out;
    if (!isPacket(packet, pktState)) {
        out.reason = Reason::NotThisPacket;
        return out;
    }
    if (packet.size() != stateSize) {
        out.reason = Reason::Length;
        return out;
    }
    const quint8 kind = byteAt(packet, headSize);
    if (kind != stateKindState && kind != stateKindAsk) {
        out.reason = Reason::Kind;
        return out;
    }
    out.kind = kind;
    out.count = (byteAt(packet, headSize + 1) << 8) | byteAt(packet, headSize + 2);
    out.digest = packet.mid(headSize + 3, keySize);
    return out;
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
    QByteArray out = proofHead(whyWord);
    out.append(fixed(chatId, keySize));
    out.append(static_cast<char>(admin));
    return out;
}

QByteArray roleAskPacket(const QByteArray& chatId, const QByteArray& member, quint8 role,
                         quint32 nonce)
{
    QByteArray out = proofHead(whyRoleAsk);
    out.append(fixed(chatId, keySize));
    out.append(fixed(member, keySize));
    out.append(static_cast<char>(role));
    appendU32(&out, nonce);
    return out;
}

QByteArray resultPacket(quint32 nonce, quint8 result)
{
    QByteArray out = proofHead(whyResult);
    appendU32(&out, nonce);
    out.append(static_cast<char>(result));
    return out;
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
    ProofRead out;
    if (!isFounderPacket(packet)) {
        out.reason = Reason::NotThisPacket;
        return out;
    }
    const quint8 why = byteAt(packet, proofPrefixSize);
    const int size = why == whyWord ? wordSize : why == whyRoleAsk ? roleAskSize : resultSize;
    if (packet.size() != size) {
        out.reason = Reason::Length;
        return out;
    }
    const int fields = proofPrefixSize + 1;
    if (why == whyWord) {
        const quint8 admin = byteAt(packet, fields + keySize);
        if (admin > 1) {
            out.reason = Reason::Admin;
            return out;
        }
        out.why = why;
        out.chatId = packet.mid(fields, keySize);
        out.admin = admin;
        return out;
    }
    out.why = why;
    if (why == whyRoleAsk) {
        out.chatId = packet.mid(fields, keySize);
        out.member = packet.mid(fields + keySize, keySize);
        out.role = byteAt(packet, fields + 2 * keySize);
        out.nonce = u32At(packet, fields + 2 * keySize + 1);
        return out;
    }
    out.nonce = u32At(packet, fields);
    out.value = byteAt(packet, fields + 4);
    return out;
}

bool newer(const Entry& entry, const Entry& held)
{
    if (entry.at() != held.at()) {
        return entry.at() > held.at();
    }
    return entry.kind() == kindBan && held.kind() == kindUnban;
}

bool goesBefore(const Entry& a, const Entry& b)
{
    if (a.at() != b.at()) {
        return a.at() < b.at();
    }
    return b < a;
}

QByteArray digest(const QVector<Entry>& entries)
{
    QVector<Entry> sorted = entries;
    std::sort(sorted.begin(), sorted.end());
    QCryptographicHash sha(QCryptographicHash::Sha256);
    sha.addData(digestLabel, digestLabelSize);
    const QVector<Entry>& inOrder = sorted;
    for (const Entry& entry : inOrder) {
        sha.addData(entry.bytes());
    }
    return sha.result();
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
    Offer out;
    if (entry.isNull()) {
        return out;
    }
    const bool deletion = entry.kind() == kindDeletion;
    QHash<QString, Entry>& pool = deletion ? deletionsHeld : registersHeld;
    const int limit = deletion ? deletionsLimit : registersLimit;
    const QString slot = slotOf(entry);
    if (pool.contains(slot)) {
        const Entry held = pool.value(slot);
        if (newer(entry, held)) {
            pool.insert(slot, entry);
            out.outcome = Outcome::Taken;
            return out;
        }
        out.outcome = entry == held ? Outcome::Same : Outcome::Older;
        return out;
    }
    pool.insert(slot, entry);
    if (pool.size() <= limit) {
        out.outcome = Outcome::Taken;
        return out;
    }
    // Past the limit the entry that goes first goes, which may be the one that came (rule 16).
    Entry gone;
    const QHash<QString, Entry>& all = pool;
    for (const Entry& one : all) {
        if (gone.isNull() || goesBefore(one, gone)) {
            gone = one;
        }
    }
    pool.remove(slotOf(gone));
    if (gone == entry) {
        out.outcome = Outcome::Limit;
        return out;
    }
    out.outcome = Outcome::Taken;
    out.gone = gone;
    return out;
}

QVector<Entry> Store::entries() const
{
    QVector<Entry> all;
    all.reserve(count());
    for (const Entry& held : registersHeld) {
        all.append(held);
    }
    for (const Entry& held : deletionsHeld) {
        all.append(held);
    }
    std::sort(all.begin(), all.end());
    return all;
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
    Taken out;
    if (!isManager(senderRole)) {
        out.reason = Reason::Role;
        return out;
    }
    const EntryRead read = readEntry(data, offset);
    if (!read.ok()) {
        out.outcome = Outcome::PassedOver;
        out.reason = read.reason;
        return out;
    }
    const Entry& e = read.entry;
    out.entry = e;
    if (e.at() > nowS + clockSlackSeconds) {
        out.reason = Reason::Future;
        return out;
    }
    if (!senderKey.isEmpty() && e.keyHex() == senderKey.toUpper()) {
        out.reason = Reason::Self;
        return out;
    }
    if (targetRole == Role::Founder) {
        out.reason = Reason::Founder;
        return out;
    }
    if (senderRole == Role::Moderator && targetRole == Role::Moderator) {
        out.reason = Reason::Moderator;
        return out;
    }
    // Every caller gives the store of the group; without one nothing is offered.
    if (store == nullptr) {
        return out;
    }
    const Offer offer = store->offer(e);
    out.outcome = offer.outcome;
    out.gone = offer.gone;
    return out;
}

quint64 writeAt(quint8 kind, quint64 heldAt, quint64 nowS)
{
    if (kind == kindDeletion || heldAt == 0) {
        return nowS;
    }
    const quint64 after = heldAt + 1;
    return after > nowS ? after : nowS;
}

bool purgeTakes(const QString& purgeKey, quint64 at, bool moment, const QString& author,
                quint64 timeS)
{
    if (purgeKey.toUpper() != author.toUpper()) {
        return false;
    }
    return moment || timeS <= at;
}

Admit admits(const Store& store, const QString& author, quint8 anchorKind, const QByteArray& anchor,
             Way way, What what, quint64 timeS, quint64 nowS)
{
    Admit out;
    if (what == What::Delete) {
        return out;
    }
    if (!anchor.isEmpty() && !store.deletionFor(author, anchorKind, anchor).isNull()) {
        out.admitted = false;
        out.keptOut = KeptOut::Deletion;
        return out;
    }
    const bool live = way == Way::Live;
    const quint64 time = live ? nowS : timeS;
    const Entry purge = store.purgeFor(author);
    if (!purge.isNull() && purge.at() >= time) {
        out.admitted = false;
        out.keptOut = KeptOut::Purge;
        return out;
    }
    const Entry held = store.registerFor(author);
    if (held.kind() == kindBan && (live || held.at() < time)) {
        out.admitted = false;
        out.keptOut = KeptOut::Ban;
    }
    return out;
}

bool sendsState(Role ourRole, int held, Role peerRole)
{
    return isManager(ourRole) && held > 0 && peerRole != Role::Observer && peerRole != Role::None;
}

qint64 stateDelayMs(qint64 drawMs)
{
    return joinDelaySeconds * 1000 + qBound<qint64>(0, drawMs, joinJitterSeconds * 1000);
}

void Asks::joined()
{
    queue.clear();
    left = asksPerJoin;
    waitingPeer.clear();
}

void Asks::stateCame(const QString& peer, Role role, const QString& theirs)
{
    if (!isManager(role)) {
        return;
    }
    for (int i = queue.size() - 1; i >= 0; --i) {
        if (queue.at(i).first == peer) {
            queue.removeAt(i);
        }
    }
    queue.append(qMakePair(peer, theirs));
}

QString Asks::next(const QString& current)
{
    if (!waitingPeer.isEmpty() || left == 0) {
        return QString();
    }
    while (!queue.isEmpty()) {
        const QPair<QString, QString> state = queue.takeFirst();
        if (state.second == current) {
            continue;
        }
        waitingPeer = state.first;
        --left;
        return waitingPeer;
    }
    return QString();
}

void Asks::ended(const QString& peer)
{
    if (peer == waitingPeer) {
        waitingPeer.clear();
    }
}

QString Asks::waiting() const
{
    return waitingPeer;
}

QVector<QByteArray> answerPackets(const QVector<Entry>& held)
{
    QVector<Entry> sorted = held;
    std::sort(sorted.begin(), sorted.end());
    QVector<QByteArray> out;
    int start = 0;
    do {
        const int end = qMin(sorted.size(), start + entriesPerPacket);
        const quint8 flags = end == sorted.size() ? flagLast : 0;
        out.append(entriesPacket(flags, sorted.mid(start, end - start)));
        start = end;
    } while (start < sorted.size());
    return out;
}

AnswerPace::AnswerPace(bool communityFounder)
    : limit(communityFounder ? founderAnswersPerMinute : answersPerMinute)
{}

bool AnswerPace::answer(Role ourRole, const QString& peer, qint64 nowMs, bool same)
{
    if (!isManager(ourRole) || same) {
        return false;
    }
    const qint64 span = answerPeerSeconds * 1000;
    while (!answered.isEmpty() && nowMs - answered.first().second >= span) {
        answered.removeFirst();
    }
    if (answered.size() >= limit) {
        return false;
    }
    const QVector<QPair<QString, qint64>>& within = answered;
    for (const QPair<QString, qint64>& one : within) {
        if (one.first == peer) {
            return false;
        }
    }
    answered.append(qMakePair(peer, nowMs));
    return true;
}

qint64 BanJoin::removeDelayMs(qint64 drawMs) const
{
    return afterSeconds * 1000 + qBound<qint64>(0, drawMs, jitterSeconds * 1000);
}

BanJoin banJoin(Role ourRole, bool banned, Role peerRole)
{
    BanJoin out;
    const bool joinerMayBeRemoved = peerRole == Role::Member || peerRole == Role::Observer;
    if (!isManager(ourRole) || !banned || !joinerMayBeRemoved) {
        return out;
    }
    out.acts = true;
    out.sends.append(Send::AtJoin);
    out.sends.append(Send::BeforeRemoval);
    if (ourRole == Role::Founder) {
        out.afterSeconds = founderRemoveSeconds;
        out.jitterSeconds = 0;
    } else {
        out.afterSeconds = removeDelaySeconds;
        out.jitterSeconds = removeJitterSeconds;
    }
    return out;
}

SelfOutcome selfOutcome(bool ourKey, bool kick, Role senderRole, Role ourRole, bool deleted)
{
    SelfOutcome out;
    if (!ourKey) {
        return out;
    }
    Line line = Line::Removed;
    if (!kick) {
        if (!isManager(senderRole) || ourRole == Role::Founder
            || (senderRole == Role::Moderator && ourRole == Role::Moderator)) {
            return out;
        }
        line = Line::Banned;
    }
    out.leave = true;
    out.line = line;
    out.joinAgain = refusesJoin(deleted ? Line::None : line) ? JoinAgain::Refused
                                                             : JoinAgain::Allowed;
    out.byItself = false;
    return out;
}

bool refusesJoin(Line line)
{
    return line == Line::Banned;
}

SheetMessage SheetMessage::ours(bool canBeNamed)
{
    SheetMessage message;
    message.named = canBeNamed;
    return message;
}

Sheet sheet(bool connected, Role ourRole, const QVector<SheetMessage>& messages)
{
    if (!isManager(ourRole) || !connected || messages.isEmpty()) {
        return Sheet();
    }
    QVector<SheetMessage> members;
    for (const SheetMessage& message : messages) {
        if (message.isPrivate || !message.named) {
            return Sheet();
        }
        if (message.author.isEmpty()) {
            continue;
        }
        if (!mayModerate(ourRole, message.role)) {
            return Sheet();
        }
        members.append(message);
    }
    if (members.isEmpty()) {
        return Sheet();
    }
    QStringList authors;
    for (const SheetMessage& member : members) {
        const QString key = member.author.toUpper();
        if (!authors.contains(key)) {
            authors.append(key);
        }
    }
    const bool one = messages.size() == 1;
    Sheet out;
    out.shown = true;
    out.several = !one;
    if (authors.size() == 1) {
        if (one) {
            out.boxes.append(Box::Report);
        }
        out.boxes.append(Box::DeleteAll);
        out.boxes.append(Box::Ban);
        const SheetMessage& first = members.first();
        if (one && first.listed && first.role == Role::Member) {
            out.boxes.append(Box::MakeObserver);
        }
        out.authors = authors;
    }
    out.deletions = members.size();
    out.own = messages.size() - members.size();
    return out;
}

Item menu(bool self, bool banned, bool connected, bool keyKnown, Role ourRole, Role targetRole)
{
    if (self || !isManager(ourRole) || !connected || !keyKnown) {
        return Item::None;
    }
    if (!mayModerate(ourRole, targetRole)) {
        return Item::None;
    }
    return banned ? Item::Unban : Item::Ban;
}

int banListRow(Role ourRole, int banned)
{
    return isManager(ourRole) && banned > 0 ? banned : 0;
}

Item founderItem(bool admin, bool checked, Role ourRole, bool self, bool listed, Role targetRole)
{
    if (!admin || !checked || ourRole != Role::Moderator) {
        return Item::None;
    }
    if (self || !listed || targetRole == Role::Founder || targetRole == Role::None) {
        return Item::None;
    }
    return targetRole == Role::Moderator ? Item::MakeMember : Item::MakeModerator;
}

} // namespace GroupModeration
} // namespace Air
