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

#include "src/model/air/airpushpreview.h"

#include "src/model/air/airgrouptopics.h"
#include "src/model/air/airmedia.h"

#include <QCryptographicHash>
#include <QMessageAuthenticationCode>
#include <QRegularExpression>
#include <QStringList>
#include <QTextBoundaryFinder>

#include <sodium.h>

#include <algorithm>

namespace Air {
namespace PushPreview {

namespace {
constexpr char presenceLabel[] = "khandaq group presence v1";
constexpr char eventLabel[] = "khandaq push event v1";
constexpr char associatedData[] = "khandaq push preview v1";
constexpr unsigned char sealedVersion = 0x01;
constexpr int nonceBytes = 12;
constexpr int tagBytes = 16;
constexpr int chatIdBytes = 32;
constexpr int peerKeyBytes = 32;

const QString kindText = QStringLiteral("text");
const QString kindVoice = QStringLiteral("voice");
const QString kindVideo = QStringLiteral("video");
const QString kindPhoto = QStringLiteral("photo");
const QString kindFile = QStringLiteral("file");
const QString kindReaction = QStringLiteral("reaction");

bool isHex(const QString& text)
{
    static const QRegularExpression hex(QStringLiteral("^[0-9A-Fa-f]+$"));
    return !text.isEmpty() && hex.match(text).hasMatch();
}

bool isHex64(const QString& text)
{
    return text.size() == 64 && isHex(text);
}

/** Null for a null or empty text, as an absent field. */
QString nonEmpty(const QString& text)
{
    return text.isEmpty() ? QString() : text;
}

bool isFileKind(const QString& kind)
{
    return kind == kindVoice || kind == kindVideo || kind == kindPhoto || kind == kindFile;
}

bool isMessageKind(const QString& kind)
{
    return kind == kindText || isFileKind(kind);
}

/**
 * A JSON string as Python writes it with ensure_ascii=False (the contract's cases): the quote, the backslash and the
 * control characters escaped, everything else as it is; a lone surrogate, which UTF-8 cannot carry, becomes U+FFFD.
 */
void appendQuoted(QString& out, const QString& value)
{
    out.append(QLatin1Char('"'));
    for (int i = 0; i < value.size(); ++i) {
        const QChar c = value.at(i);
        switch (c.unicode()) {
        case '"':
            out.append(QStringLiteral("\\\""));
            break;
        case '\\':
            out.append(QStringLiteral("\\\\"));
            break;
        case '\n':
            out.append(QStringLiteral("\\n"));
            break;
        case '\r':
            out.append(QStringLiteral("\\r"));
            break;
        case '\t':
            out.append(QStringLiteral("\\t"));
            break;
        case '\b':
            out.append(QStringLiteral("\\b"));
            break;
        case '\f':
            out.append(QStringLiteral("\\f"));
            break;
        default:
            if (c.unicode() < 0x20) {
                out.append(QStringLiteral("\\u%1").arg(c.unicode(), 4, 16, QLatin1Char('0')));
            } else if (c.isHighSurrogate() && i + 1 < value.size() && value.at(i + 1).isLowSurrogate()) {
                out.append(c).append(value.at(i + 1));
                ++i;
            } else if (c.isSurrogate()) {
                out.append(QChar(0xFFFD));
            } else {
                out.append(c);
            }
            break;
        }
    }
    out.append(QLatin1Char('"'));
}

void appendField(QString& out, const char* name, const QString& value)
{
    if (value.isNull()) {
        return;
    }
    out.append(QStringLiteral(",\"%1\":").arg(QLatin1String(name)));
    appendQuoted(out, value);
}

/** The index after the first maxCharacters user-perceived characters of text (its length when it has fewer). */
int wholeCharactersEnd(const QString& text, int maxCharacters)
{
    if (maxCharacters <= 0) {
        return 0;
    }
    QTextBoundaryFinder finder(QTextBoundaryFinder::Grapheme, text);
    int count = 0;
    int position = 0;
    while (count < maxCharacters) {
        const int next = finder.toNextBoundary();
        if (next < 0) {
            return text.size();
        }
        position = next;
        ++count;
    }
    return position;
}

QByteArray hmac(const QByteArray& key, const QByteArray& message)
{
    return QMessageAuthenticationCode::hash(message, key, QCryptographicHash::Sha256);
}
} // namespace

QByteArray routeAbilityPacket()
{
    QByteArray packet;
    packet.append(static_cast<char>(packetId));
    packet.append(static_cast<char>(subtypeRouteAbility));
    packet.append(static_cast<char>(packetVersion));
    packet.append(static_cast<char>(wakesRoute));
    return packet;
}

QByteArray keyFromPacket(const QByteArray& packet)
{
    if (packet.size() != keyPacketBytes || static_cast<unsigned char>(packet.at(0)) != packetId
        || static_cast<unsigned char>(packet.at(1)) != subtypeKey
        || static_cast<unsigned char>(packet.at(2)) != packetVersion) {
        return QByteArray();
    }
    return packet.mid(3, keyBytes);
}

bool hashesFromPacket(const QByteArray& packet, unsigned char subtype, QVector<QByteArray>* hashes)
{
    if (packet.size() < 4 || static_cast<unsigned char>(packet.at(0)) != packetId
        || static_cast<unsigned char>(packet.at(1)) != subtype
        || static_cast<unsigned char>(packet.at(2)) != packetVersion) {
        return false;
    }
    const int count = static_cast<unsigned char>(packet.at(3));
    if (count > maxHashes || packet.size() != 4 + count * hashBytes) {
        return false;
    }
    QVector<QByteArray> out;
    out.reserve(count);
    for (int i = 0; i < count; ++i) {
        const QByteArray hash = packet.mid(4 + i * hashBytes, hashBytes);
        if (!out.contains(hash)) {
            out.append(hash);
        }
    }
    if (hashes != nullptr) {
        *hashes = out;
    }
    return true;
}

bool take(const QByteArray& packet, bool fromFriend, FriendKept* kept)
{
    if (!fromFriend || kept == nullptr || packet.size() < 2) {
        return false;
    }
    QVector<QByteArray> hashes;
    switch (static_cast<unsigned char>(packet.at(1))) {
    case subtypeKey: {
        const QByteArray key = keyFromPacket(packet);
        if (key.isEmpty() || key == kept->key) {
            return false;
        }
        kept->key = key;
        return true;
    }
    case subtypePresence:
        if (!hashesFromPacket(packet, subtypePresence, &hashes) || hashes == kept->presence) {
            return false;
        }
        kept->presence = hashes;
        return true;
    case subtypeGroupWake:
        if (!hashesFromPacket(packet, subtypeGroupWake, &hashes) || hashes == kept->groupWake) {
            return false;
        }
        kept->groupWake = hashes;
        return true;
    default:
        return false;
    }
}

QByteArray presenceHash(const QByteArray& chatId, const QByteArray& peerKey)
{
    if (chatId.size() != chatIdBytes || peerKey.size() != peerKeyBytes) {
        return QByteArray();
    }
    QCryptographicHash sha(QCryptographicHash::Sha256);
    sha.addData(presenceLabel, static_cast<int>(sizeof(presenceLabel) - 1));
    sha.addData(chatId);
    sha.addData(peerKey);
    return sha.result().left(hashBytes);
}

QString textEventKey(const QString& msgV3Hash)
{
    return isHex64(msgV3Hash) ? QStringLiteral("t:") + msgV3Hash.toUpper() : QString();
}

QString fileEventKey(const QString& fileId)
{
    return isHex64(fileId) ? QStringLiteral("f:") + fileId.toUpper() : QString();
}

QString reactionEventKey(const QString& anchor, const QString& emoji)
{
    if (!isHex(anchor) || emoji.isEmpty()) {
        return QString();
    }
    return QStringLiteral("r:") + anchor.toUpper() + QLatin1Char(':') + emoji;
}

QString groupTextEventKey(quint32 messageId, const QString& peerKey)
{
    if (!isHex64(peerKey)) {
        return QString();
    }
    return QStringLiteral("gt:") + QStringLiteral("%1").arg(messageId, 8, 16, QLatin1Char('0')).toUpper()
           + QLatin1Char(':') + peerKey.toUpper();
}

QString groupFileEventKey(const QString& fileHash)
{
    return isHex64(fileHash) ? QStringLiteral("gf:") + fileHash.toUpper() : QString();
}

QString fileKind(const QString& fileName)
{
    switch (Air::fileKindOf(fileName.trimmed())) {
    case Air::FileKind::Voice:
        return kindVoice;
    case Air::FileKind::Video:
    case Air::FileKind::Circle:
        return kindVideo;
    case Air::FileKind::Photo:
        return kindPhoto;
    case Air::FileKind::File:
        break;
    }
    return kindFile;
}

QString firstCharacters(const QString& text, int maxCharacters)
{
    if (text.isNull()) {
        return QString();
    }
    return text.left(wholeCharactersEnd(text, maxCharacters));
}

Payload Payload::text(const QString& text, const QString& msgV3Hash, const QString& senderName, qint64 ts)
{
    Payload p;
    p.kind = kindText;
    p.body = nonEmpty(firstCharacters(text, textCharacters));
    p.eventKey = textEventKey(msgV3Hash);
    p.senderName = nonEmpty(firstCharacters(senderName, nameCharacters));
    p.ts = ts;
    return p;
}

Payload Payload::call(const QString& senderName, qint64 ts)
{
    Payload p;
    p.kind = QStringLiteral("call");
    p.senderName = nonEmpty(firstCharacters(senderName, nameCharacters));
    p.ts = ts;
    return p;
}

void Payload::inTopic(const QString& topic, const QString& title)
{
    const bool known = GroupTopics::isTopicId(topic);
    topicId = known ? topic : QString();
    topicTitle = known ? nonEmpty(firstCharacters(title, nameCharacters)) : QString();
}

Shows newestShows(qint64 textMs, qint64 callMs)
{
    if (callMs > 0 && callMs > textMs) {
        return Shows::Call;
    }
    return textMs > 0 ? Shows::Text : Shows::Nothing;
}

Payload Payload::file(const QString& fileName, const QString& fileId, const QString& senderName, qint64 ts)
{
    Payload p;
    p.kind = fileKind(fileName);
    p.body = p.kind == kindFile ? nonEmpty(fileName) : QString();
    p.eventKey = fileEventKey(fileId);
    p.senderName = nonEmpty(firstCharacters(senderName, nameCharacters));
    p.ts = ts;
    return p;
}

Payload Payload::reaction(const QString& emoji, const QString& reactedKind, const QString& reactedText,
                          const QString& anchor, const QString& senderName, qint64 ts)
{
    Payload p;
    p.kind = kindReaction;
    p.emoji = nonEmpty(emoji);
    p.reactedKind = isMessageKind(reactedKind) ? reactedKind : QString();
    p.body = p.reactedKind == kindText ? nonEmpty(firstCharacters(reactedText, reactedTextCharacters)) : QString();
    p.eventKey = reactionEventKey(anchor, emoji);
    p.senderName = nonEmpty(firstCharacters(senderName, nameCharacters));
    p.ts = ts;
    return p;
}

namespace {
void inGroup(Payload& p, const QString& groupName, const QString& groupId)
{
    p.groupName = nonEmpty(firstCharacters(groupName, nameCharacters));
    p.groupId = isHex64(groupId) ? groupId.toUpper() : QString();
}
} // namespace

Payload Payload::groupReaction(const QString& emoji, const QString& reactedKind, const QString& reactedText,
                               const QString& anchor, const QString& groupName, const QString& groupId,
                               const QString& senderName, qint64 ts)
{
    Payload p = Payload::reaction(emoji, reactedKind, reactedText, anchor, senderName, ts);
    inGroup(p, groupName, groupId);
    return p;
}

Payload Payload::groupText(const QString& text, quint32 messageId, const QString& senderPeerKey,
                           const QString& groupName, const QString& groupId, const QString& senderName, qint64 ts)
{
    Payload p = Payload::text(text, QString(), senderName, ts);
    p.eventKey = groupTextEventKey(messageId, senderPeerKey);
    inGroup(p, groupName, groupId);
    return p;
}

Payload Payload::waitingGroupText(const QString& text, const QString& senderPeerKey, const QString& groupName,
                                  const QString& groupId, const QString& senderName, qint64 ts)
{
    Payload p = Payload::text(text, QString(), senderName, ts);
    p.groupPeerKey = isHex64(senderPeerKey) ? senderPeerKey.toUpper() : QString();
    inGroup(p, groupName, groupId);
    return p;
}

Payload Payload::groupFile(const QString& fileName, const QString& fileHash, const QString& groupName,
                           const QString& groupId, const QString& senderName, qint64 ts)
{
    Payload p = Payload::file(fileName, QString(), senderName, ts);
    p.eventKey = groupFileEventKey(fileHash);
    inGroup(p, groupName, groupId);
    return p;
}

QByteArray Payload::serialize() const
{
    QString json = QStringLiteral("{\"v\":1");
    appendField(json, "k", kind);
    appendField(json, "b", body);
    appendField(json, "rk", reactedKind);
    appendField(json, "e", emoji);
    appendField(json, "n", senderName);
    appendField(json, "g", groupName);
    appendField(json, "gid", groupId);
    appendField(json, "gp", groupPeerKey);
    json.append(QStringLiteral(",\"ts\":%1").arg(ts));
    appendField(json, "h", eventKey);
    if (mention >= 0) {
        json.append(QStringLiteral(",\"m\":%1").arg(mention));
    }
    appendField(json, "tid", topicId);
    appendField(json, "tt", topicTitle);
    json.append(QLatin1Char('}'));
    return json.toUtf8();
}

QByteArray Payload::toJson()
{
    QByteArray json = serialize();
    if (json.size() <= maxPlaintextBytes) {
        return json;
    }
    // KHANDAQ (GRP-16, rule 39): the topic's title goes whole before anything is cut; tid stays.
    topicTitle = QString();
    // The longest whole-character prefix of each field in turn with which the JSON fits, searched by halves: the JSON
    // grows with the prefix. A field with nothing left goes.
    // KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md "Over 900 bytes"): the sender's name is never cut, as
    // on the phones; a preview that still does not fit is not made.
    for (QString* field : {&body, &groupName}) {
        if (field->isNull() || serialize().size() <= maxPlaintextBytes) {
            continue;
        }
        const QString value = *field;
        int lo = 0;
        int hi = value.size() - 1;
        while (lo < hi) {
            const int mid = lo + (hi - lo + 1) / 2;
            *field = value.left(wholeCharactersEnd(value, mid));
            if (serialize().size() <= maxPlaintextBytes) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        *field = lo > 0 ? value.left(wholeCharactersEnd(value, lo)) : QString();
    }
    json = serialize();
    return json.size() <= maxPlaintextBytes ? json : QByteArray();
}

QString onlyClaimant(const QVector<Claims>& claims, const QByteArray& hash)
{
    if (hash.isEmpty()) {
        return QString();
    }
    QString found;
    for (const Claims& claim : claims) {
        if (!claim.hashes.contains(hash)) {
            continue;
        }
        if (!found.isEmpty()) {
            return QString();
        }
        found = claim.contact;
    }
    return found;
}

QVector<GroupWakeTarget> groupWakeTargets(const QByteArray& chatId, const QSet<QByteArray>& members,
                                          const QVector<Claims>& wakeSets,
                                          const std::function<bool(const QByteArray& member)>& memberConnected,
                                          const std::function<bool(const QString& contact)>& contactCanBeWoken)
{
    QList<QByteArray> ordered = members.values();
    std::sort(ordered.begin(), ordered.end());
    QVector<GroupWakeTarget> targets;
    QSet<QString> taken;
    for (const QByteArray& member : ordered) {
        const QString contact = onlyClaimant(wakeSets, presenceHash(chatId, member));
        if (contact.isEmpty() || taken.contains(contact) || memberConnected(member) || !contactCanBeWoken(contact)) {
            continue;
        }
        taken.insert(contact);
        targets.append(GroupWakeTarget{contact, member});
    }
    return targets;
}

QString seal(const QByteArray& key, const QByteArray& plaintext)
{
    QByteArray nonce(nonceBytes, '\0');
    randombytes_buf(nonce.data(), static_cast<size_t>(nonce.size()));
    return seal(key, plaintext, nonce);
}

QString seal(const QByteArray& key, const QByteArray& plaintext, const QByteArray& nonce)
{
    if (key.size() != keyBytes || nonce.size() != nonceBytes || sodium_init() < 0) {
        return QString();
    }
    QByteArray out(1 + nonceBytes + plaintext.size() + tagBytes, '\0');
    out[0] = static_cast<char>(sealedVersion);
    std::copy(nonce.cbegin(), nonce.cend(), out.begin() + 1);
    unsigned long long sealedLength = 0;
    const int failed = crypto_aead_chacha20poly1305_ietf_encrypt(
        reinterpret_cast<unsigned char*>(out.data()) + 1 + nonceBytes, &sealedLength,
        reinterpret_cast<const unsigned char*>(plaintext.constData()), static_cast<unsigned long long>(plaintext.size()),
        reinterpret_cast<const unsigned char*>(associatedData), sizeof(associatedData) - 1, nullptr,
        reinterpret_cast<const unsigned char*>(nonce.constData()),
        reinterpret_cast<const unsigned char*>(key.constData()));
    if (failed != 0 || sealedLength != static_cast<unsigned long long>(plaintext.size() + tagBytes)) {
        return QString();
    }
    const QString preview =
        QString::fromLatin1(out.toBase64(QByteArray::Base64UrlEncoding | QByteArray::OmitTrailingEquals));
    return preview.size() <= maxPreviewChars ? preview : QString();
}

QByteArray open(const QByteArray& key, const QString& preview)
{
    static const QRegularExpression base64Url(QStringLiteral("^[A-Za-z0-9_-]+$"));
    if (key.size() != keyBytes || preview.isEmpty() || preview.size() > maxPreviewChars
        || !base64Url.match(preview).hasMatch() || sodium_init() < 0) {
        return QByteArray();
    }
    const QByteArray in = QByteArray::fromBase64(preview.toLatin1(), QByteArray::Base64UrlEncoding);
    if (in.size() < 1 + nonceBytes + tagBytes || static_cast<unsigned char>(in.at(0)) != sealedVersion) {
        return QByteArray();
    }
    QByteArray out(in.size() - 1 - nonceBytes - tagBytes, '\0');
    unsigned long long openedLength = 0;
    const int failed = crypto_aead_chacha20poly1305_ietf_decrypt(
        reinterpret_cast<unsigned char*>(out.data()), &openedLength, nullptr,
        reinterpret_cast<const unsigned char*>(in.constData()) + 1 + nonceBytes,
        static_cast<unsigned long long>(in.size() - 1 - nonceBytes),
        reinterpret_cast<const unsigned char*>(associatedData), sizeof(associatedData) - 1,
        reinterpret_cast<const unsigned char*>(in.constData()) + 1,
        reinterpret_cast<const unsigned char*>(key.constData()));
    if (failed != 0) {
        return QByteArray();
    }
    out.resize(static_cast<int>(openedLength));
    return out;
}

QString eventId(const QByteArray& key, const QString& eventKey)
{
    if (key.size() != keyBytes || eventKey.isEmpty()) {
        return QString();
    }
    const QByteArray message = QByteArray(eventLabel) + eventKey.toUtf8();
    return QString::fromLatin1(hmac(key, message).toHex().left(eventIdChars));
}

QString randomEventId()
{
    QByteArray bytes(eventIdChars / 2, '\0');
    randombytes_buf(bytes.data(), static_cast<size_t>(bytes.size()));
    return QString::fromLatin1(bytes.toHex());
}

} // namespace PushPreview
} // namespace Air
