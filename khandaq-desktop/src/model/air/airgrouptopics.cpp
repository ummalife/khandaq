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

#include "airgrouptopics.h"

#include "src/model/air/airfileline.h"

#include <QCryptographicHash>

#include <algorithm>
#include <limits>

namespace Air {
namespace GroupTopics {

namespace {
static_assert(sizeof(blockPrefix) == 7 && sizeof(eventPrefix) == 8,
              "the prefixes of rules 1 and 6");
static_assert(sizeof(digestLabel) == static_cast<size_t>(digestLabelSize + 1),
              "digestLabelSize counts digestLabel");
static_assert(sizeof(topicTag) == static_cast<size_t>(topicTagSize),
              "topicTagSize counts topicTag");
static_assert(sizeof(GroupModeration::magic) + 2 == static_cast<size_t>(headSize),
              "the head: the magic, the version and the id");
static_assert(topicFixedSize == headSize + 2 + idBytes + 8 + keyBytes + 8 + 1 + 1 + 8 + 1,
              "a topic packet without its icon and its title");
static_assert(offsetIconLength == headSize + 2 + idBytes + 8 + keyBytes + 8,
              "the icon length of a topic packet");

/** The bytes of a record but its icon and its title: from its id to closed (rule 23). */
constexpr int recordFixedSize = topicFixedSize - headSize - 2;
constexpr char zeroId[] = "0000000000000000";
constexpr char footer[] = "[KQ/end]";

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

quint64 u64At(const QByteArray& bytes, int at)
{
    quint64 value = 0;
    for (int i = 0; i < 8; ++i) {
        value = (value << 8) | byteAt(bytes, at + i);
    }
    return value;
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

bool isIdDigit(uint c)
{
    return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
}

/** Unicode category Cc: U+0000 to U+001F and U+007F to U+009F. */
bool isControl(uint c)
{
    return c < 0x20 || (c >= 0x7F && c <= 0x9F);
}

bool isIconAscii(uint c)
{
    for (const char* each = iconAscii; *each != '\0'; ++each) {
        if (c == static_cast<uint>(*each)) {
            return true;
        }
    }
    return false;
}

/**
 * The code point of text at, and how many UTF-16 units it takes: a pair of them is one code point,
 * half of a pair stands alone as itself.
 */
uint codePointAt(const QString& text, int at, int* units)
{
    const QChar first = text.at(at);
    if (first.isHighSurrogate() && at + 1 < text.size() && text.at(at + 1).isLowSurrogate()) {
        *units = 2;
        return QChar::surrogateToUcs4(first, text.at(at + 1));
    }
    *units = 1;
    return first.unicode();
}

/** `at`: 1 to 20 ASCII digits, the first not 0, below 2^64. */
bool readAt(const QString& text, quint64* at)
{
    if (text.isEmpty() || text.size() > atMaxDigits || text.at(0) == QLatin1Char('0')) {
        return false;
    }
    quint64 value = 0;
    for (const QChar c : text) {
        if (c < QLatin1Char('0') || c > QLatin1Char('9')) {
            return false;
        }
        const quint64 digit = static_cast<quint64>(c.unicode() - '0');
        if (value > (std::numeric_limits<quint64>::max() - digit) / 10) {
            return false;
        }
        value = value * 10 + digit;
    }
    *at = value;
    return true;
}

/** base64url without padding (RFC 4648 section 5). */
QString b64(const QByteArray& raw)
{
    return QString::fromLatin1(
        raw.toBase64(QByteArray::Base64UrlEncoding | QByteArray::OmitTrailingEquals));
}

/** Unpadded base64url, canonical: what encodes back to the same characters; else false. */
bool unb64(const QString& text, QByteArray* raw)
{
    for (const QChar c : text) {
        const ushort u = c.unicode();
        const bool letter = (u >= 'A' && u <= 'Z') || (u >= 'a' && u <= 'z');
        if (!letter && !(u >= '0' && u <= '9') && u != '-' && u != '_') {
            return false;
        }
    }
    if (text.size() % 4 == 1) {
        return false;
    }
    const QByteArray decoded = QByteArray::fromBase64(text.toLatin1(), QByteArray::Base64UrlEncoding);
    if (b64(decoded) != text) {
        return false;
    }
    *raw = decoded;
    return true;
}

/** The lines of section 7 for new, edit, close and open, in the order of wireLanguages. */
const QStringList& templates()
{
    static const QStringList lines = {
        QStringLiteral("New topic: \u00ab%1\u00bb"),
        QStringLiteral("Topic renamed: \u00ab%1\u00bb"),
        QStringLiteral("Topic closed: \u00ab%1\u00bb"),
        QStringLiteral("Topic reopened: \u00ab%1\u00bb"),
        QStringLiteral("\u041d\u043e\u0432\u0430\u044f \u0442\u0435\u043c\u0430: \u00ab%1\u00bb"),
        QStringLiteral("\u0422\u0435\u043c\u0430 \u043f\u0435\u0440\u0435\u0438\u043c\u0435\u043d"
                       "\u043e\u0432\u0430\u043d\u0430: \u00ab%1\u00bb"),
        QStringLiteral("\u0422\u0435\u043c\u0430 \u0437\u0430\u043a\u0440\u044b\u0442\u0430: "
                       "\u00ab%1\u00bb"),
        QStringLiteral("\u0422\u0435\u043c\u0430 \u0441\u043d\u043e\u0432\u0430 \u043e\u0442\u043a"
                       "\u0440\u044b\u0442\u0430: \u00ab%1\u00bb"),
        QStringLiteral("\u0645\u0648\u0636\u0648\u0639 \u062c\u062f\u064a\u062f: \u00ab%1\u00bb"),
        QStringLiteral("\u062a\u0645\u062a \u0625\u0639\u0627\u062f\u0629 \u062a\u0633\u0645\u064a"
                       "\u0629 \u0627\u0644\u0645\u0648\u0636\u0648\u0639: \u00ab%1\u00bb"),
        QStringLiteral("\u062a\u0645 \u0625\u063a\u0644\u0627\u0642 \u0627\u0644\u0645\u0648\u0636"
                       "\u0648\u0639: \u00ab%1\u00bb"),
        QStringLiteral("\u062a\u0645\u062a \u0625\u0639\u0627\u062f\u0629 \u0641\u062a\u062d "
                       "\u0627\u0644\u0645\u0648\u0636\u0648\u0639: \u00ab%1\u00bb"),
        QStringLiteral("\u65b0\u8bdd\u9898\uff1a\u300c%1\u300d"),
        QStringLiteral("\u8bdd\u9898\u5df2\u91cd\u547d\u540d\uff1a\u300c%1\u300d"),
        QStringLiteral("\u8bdd\u9898\u5df2\u5173\u95ed\uff1a\u300c%1\u300d"),
        QStringLiteral("\u8bdd\u9898\u5df2\u91cd\u65b0\u5f00\u542f\uff1a\u300c%1\u300d"),
    };
    return lines;
}

/** The words for a topic with no title, in the order of wireLanguages. */
const QStringList& unnamedWords()
{
    static const QStringList words = {
        QStringLiteral("Unnamed topic"),
        QStringLiteral("\u0422\u0435\u043c\u0430 \u0431\u0435\u0437 \u043d\u0430\u0437\u0432\u0430"
                       "\u043d\u0438\u044f"),
        QStringLiteral("\u0645\u0648\u0636\u0648\u0639 \u0628\u0644\u0627 \u0627\u0633\u0645"),
        QStringLiteral("\u672a\u547d\u540d\u8bdd\u9898"),
    };
    return words;
}

int languageIndex(const QString& language)
{
    for (int i = 0; i < wireLanguageCount; ++i) {
        if (language == QLatin1String(wireLanguages[i])) {
            return i;
        }
    }
    return 0;
}

int opIndex(Op op)
{
    switch (op) {
    case Op::New:
        return 0;
    case Op::Edit:
        return 1;
    case Op::Close:
        return 2;
    case Op::Open:
        return 3;
    }
    return 0;
}

/** The bytes that order two names of one time: icon length, icon, title length, title. */
QByteArray namedBytes(const Topic& topic)
{
    QByteArray out;
    out.append(static_cast<char>(topic.icon.size()));
    out.append(topic.icon);
    out.append(static_cast<char>(topic.title.size()));
    out.append(topic.title);
    return out;
}

/** Rule 18: the smaller openedAt; of two equal, the smaller key. */
bool openedNewer(const Topic& held, const Topic& came)
{
    if (!came.opened() || !held.opened()) {
        return came.opened() && !held.opened();
    }
    return came.openedAt < held.openedAt
           || (came.openedAt == held.openedAt
               && GroupModeration::compareBytes(came.opener, held.opener) < 0);
}

/** Rule 18: the greater namedAt; of two equal, the greater bytes of the name. */
bool namedNewer(const Topic& held, const Topic& came)
{
    if (!came.named() || !held.named()) {
        return came.named() && !held.named();
    }
    return came.namedAt > held.namedAt
           || (came.namedAt == held.namedAt
               && GroupModeration::compareBytes(namedBytes(came), namedBytes(held)) > 0);
}

/** Rule 18: the greater stateAt; of two equal, closed. */
bool stateNewer(const Topic& held, const Topic& came)
{
    if (!came.stated() || !held.stated()) {
        return came.stated() && !held.stated();
    }
    return came.stateAt > held.stateAt
           || (came.stateAt == held.stateAt && came.closed && !held.closed);
}

/**
 * Rule 19: whether a goes before b past the limit: one not opened before one opened, then the
 * greater openedAt, then the greater id.
 */
bool goesBefore(const QString& a, const Topic& ta, const QString& b, const Topic& tb)
{
    if (ta.opened() != tb.opened()) {
        return !ta.opened();
    }
    if (ta.openedAt != tb.openedAt) {
        return ta.openedAt > tb.openedAt;
    }
    return a > b;
}

/** The magic, the version and the id of the packet 02 71, then its kind (rule 22). */
QByteArray packetHead(quint8 kind)
{
    QByteArray out(reinterpret_cast<const char*>(GroupModeration::magic), GroupModeration::magicSize);
    out.append(static_cast<char>(version));
    out.append(static_cast<char>(pktTopics));
    out.append(static_cast<char>(kind));
    return out;
}

PacketRead dropped(Reason reason)
{
    PacketRead read;
    read.reason = reason;
    return read;
}

/** A time further ahead of now than the clocks may differ; compared so that nothing wraps. */
bool ahead(quint64 at, quint64 nowS)
{
    return at > nowS && at - nowS > clockSlackSeconds;
}

Taking taking(Outcome outcome, Reason reason)
{
    Taking out;
    out.outcome = outcome;
    out.reason = reason;
    return out;
}

/** Rule 35: when the topics held stand in the list: their latest message, else when opened. */
qint64 heldTime(const QString& id, const QMap<QString, quint64>& openedAt,
                const QMap<QString, qint64>& latestMs)
{
    const auto latest = latestMs.constFind(id);
    if (latest != latestMs.constEnd()) {
        return latest.value();
    }
    return static_cast<qint64>(openedAt.value(id) * 1000);
}
} // namespace

QString opName(Op op)
{
    switch (op) {
    case Op::New:
        return QStringLiteral("new");
    case Op::Edit:
        return QStringLiteral("edit");
    case Op::Close:
        return QStringLiteral("close");
    case Op::Open:
        return QStringLiteral("open");
    }
    return QString();
}

QString outcomeName(Outcome outcome)
{
    switch (outcome) {
    case Outcome::Taken:
        return QStringLiteral("taken");
    case Outcome::Unchanged:
        return QStringLiteral("unchanged");
    case Outcome::Limit:
        return QStringLiteral("limit");
    case Outcome::Dropped:
        return QStringLiteral("dropped");
    case Outcome::NotEvent:
        return QStringLiteral("notEvent");
    }
    return QString();
}

QString reasonName(Reason reason)
{
    switch (reason) {
    case Reason::None:
        return QString();
    case Reason::Prefix:
        return QStringLiteral("prefix");
    case Reason::Length:
        return QStringLiteral("length");
    case Reason::Hex:
        return QStringLiteral("hex");
    case Reason::Zero:
        return QStringLiteral("zero");
    case Reason::End:
        return QStringLiteral("end");
    case Reason::Fields:
        return QStringLiteral("fields");
    case Reason::Id:
        return QStringLiteral("id");
    case Reason::Op:
        return QStringLiteral("op");
    case Reason::At:
        return QStringLiteral("at");
    case Reason::Icon:
        return QStringLiteral("icon");
    case Reason::Title:
        return QStringLiteral("title");
    case Reason::Opened:
        return QStringLiteral("opened");
    case Reason::Named:
        return QStringLiteral("named");
    case Reason::State:
        return QStringLiteral("state");
    case Reason::Empty:
        return QStringLiteral("empty");
    case Reason::NotThisPacket:
        return QStringLiteral("notThisPacket");
    case Reason::Kind:
        return QStringLiteral("kind");
    case Reason::IconLength:
        return QStringLiteral("iconLength");
    case Reason::TitleLength:
        return QStringLiteral("titleLength");
    case Reason::Private:
        return QStringLiteral("private");
    case Reason::Edit:
        return QStringLiteral("edit");
    case Reason::Confirmed:
        return QStringLiteral("confirmed");
    case Reason::Role:
        return QStringLiteral("role");
    case Reason::Future:
        return QStringLiteral("future");
    }
    return QString();
}

QString atJoinName(AtJoin what)
{
    switch (what) {
    case AtJoin::Nothing:
        return QStringLiteral("nothing");
    case AtJoin::State:
        return QStringLiteral("state");
    case AtJoin::List:
        return QStringLiteral("list");
    }
    return QString();
}

bool readOp(const QString& name, Op* op)
{
    const Op ops[] = {Op::New, Op::Edit, Op::Close, Op::Open};
    for (const Op each : ops) {
        if (name == opName(each)) {
            *op = each;
            return true;
        }
    }
    return false;
}

bool names(Op op)
{
    return op == Op::New || op == Op::Edit;
}

BlockRead readBlock(const QString& text)
{
    BlockRead read;
    read.rest = text;
    if (!text.startsWith(QLatin1String(blockPrefix))) {
        read.reason = Reason::Prefix;
        return read;
    }
    // By code points, as the reference counts them: 16 after the prefix, and "]" the next one.
    const int from = static_cast<int>(sizeof(blockPrefix)) - 1;
    int at = from;
    int digits = 0;
    bool hex = true;
    while (digits < idDigits && at < text.size()) {
        int units = 0;
        hex = isIdDigit(codePointAt(text, at, &units)) && hex;
        at += units;
        ++digits;
    }
    if (digits < idDigits || at >= text.size() || text.at(at) != QLatin1Char(']')) {
        read.reason = Reason::Length;
        return read;
    }
    if (!hex) {
        read.reason = Reason::Hex;
        return read;
    }
    const QString topic = text.mid(from, at - from);
    if (topic == QLatin1String(zeroId)) {
        read.reason = Reason::Zero;
        return read;
    }
    int rest = at + 1;
    if (rest < text.size() && text.at(rest) == QLatin1Char('\n')) {
        ++rest;
    }
    read.topic = topic;
    read.rest = text.mid(rest);
    return read;
}

QString withoutBlock(const QString& text)
{
    const BlockRead read = readBlock(text);
    return read.topic.isEmpty() ? text : read.rest;
}

QString writeBlock(const QString& topic, const QString& text)
{
    if (!isTopicId(topic)) {
        return text;
    }
    return QLatin1String(blockPrefix) + topic + QStringLiteral("]\n") + text;
}

bool isTopicId(const QString& id)
{
    if (id.size() != idDigits || id == QLatin1String(zeroId)) {
        return false;
    }
    for (const QChar c : id) {
        if (!isIdDigit(c.unicode())) {
            return false;
        }
    }
    return true;
}

bool EventRead::isEvent() const
{
    return !event.topic.isEmpty();
}

EventRead readEvent(const QString& text)
{
    EventRead read;
    if (!text.startsWith(QLatin1String(eventPrefix))) {
        read.reason = Reason::Prefix;
        return read;
    }
    const int end = text.indexOf(QLatin1Char(']'));
    if (end < 0) {
        read.reason = Reason::End;
        return read;
    }
    // What stands between "[KQ|" and the first "]", every field kept, an empty one too.
    const int from = 4;
    const QStringList fields = text.mid(from, end - from).split(QLatin1Char('|'));
    if (fields.size() != 6) {
        read.reason = Reason::Fields;
        return read;
    }
    const QString& topic = fields.at(1);
    const QString& icon = fields.at(4);
    const QString& title64 = fields.at(5);
    if (!isTopicId(topic)) {
        read.reason = Reason::Id;
        return read;
    }
    Op op = Op::New;
    if (!readOp(fields.at(2), &op)) {
        read.reason = Reason::Op;
        return read;
    }
    quint64 at = 0;
    if (!readAt(fields.at(3), &at)) {
        read.reason = Reason::At;
        return read;
    }
    QString title;
    if (names(op)) {
        if (!iconOk(icon)) {
            read.reason = Reason::Icon;
            return read;
        }
        QByteArray raw;
        if (unb64(title64, &raw)) {
            title = titleOf(raw);
        }
        if (title.isNull()) {
            read.reason = Reason::Title;
            return read;
        }
    } else {
        if (!icon.isEmpty()) {
            read.reason = Reason::Icon;
            return read;
        }
        if (!title64.isEmpty()) {
            read.reason = Reason::Title;
            return read;
        }
    }
    read.event.topic = topic;
    read.event.op = op;
    read.event.at = at;
    read.event.icon = names(op) ? icon : QString();
    read.event.title = title;
    return read;
}

QString wireLanguage(const QString& language)
{
    for (const char* each : wireLanguages) {
        if (language == QLatin1String(each)) {
            return language;
        }
    }
    return QLatin1String(wireLanguages[0]);
}

QString sentence(Op op, const QString& title, const QString& language)
{
    const int index = languageIndex(wireLanguage(language));
    QString name = title.isNull() ? unnamedWords().at(index) : title;
    const QString end = QLatin1String(footer);
    while (name.contains(end)) {
        name.remove(end);
    }
    QString line = templates().at(index * 4 + opIndex(op));
    return line.replace(QStringLiteral("%1"), name);
}

QString writeEvent(const QString& topic, Op op, quint64 at, const QString& icon,
                   const QString& title, const QString& language, const QString& heldTitle)
{
    const bool naming = names(op);
    if (!isTopicId(topic)
        || (naming && (title.isNull() || !iconOk(icon) || titleOf(title.toUtf8()).isNull()))) {
        return QString();
    }
    const QString block = QLatin1String(eventPrefix) + topic + QLatin1Char('|') + opName(op)
                          + QLatin1Char('|') + QString::number(at) + QLatin1Char('|')
                          + (naming ? icon : QString()) + QLatin1Char('|')
                          + (naming ? b64(title.toUtf8()) : QString()) + QLatin1Char(']');
    return block + QLatin1Char('\n') + sentence(op, naming ? title : heldTitle, language);
}

bool iconOk(const QString& icon)
{
    if (icon.isEmpty()) {
        return true;
    }
    if (icon.toUtf8().size() > iconMaxBytes) {
        return false;
    }
    bool wide = false;
    for (int i = 0; i < icon.size();) {
        int units = 0;
        const uint c = codePointAt(icon, i, &units);
        i += units;
        if (isControl(c) || c == 0xFFFD || (c >= 0xD800 && c <= 0xDFFF)) {
            return false;
        }
        if (c >= 0x80) {
            wide = true;
        } else if (!isIconAscii(c)) {
            return false;
        }
    }
    return wide;
}

QString titleOf(const QByteArray& raw)
{
    if (raw.size() < 1 || raw.size() > titleMaxBytes || !validUtf8(raw)) {
        return QString();
    }
    const QString title = QString::fromUtf8(raw);
    for (const QChar c : title) {
        if (isControl(c.unicode())) {
            return QString();
        }
    }
    return title;
}

bool validUtf8(const QByteArray& bytes)
{
    int i = 0;
    while (i < bytes.size()) {
        const quint8 b0 = byteAt(bytes, i);
        if (b0 < 0x80) {
            ++i;
            continue;
        }
        int more = 0;
        quint8 low = 0x80;
        quint8 high = 0xBF;
        if (b0 >= 0xC2 && b0 <= 0xDF) {
            more = 1;
        } else if (b0 == 0xE0) {
            more = 2;
            low = 0xA0;
        } else if ((b0 >= 0xE1 && b0 <= 0xEC) || b0 == 0xEE || b0 == 0xEF) {
            more = 2;
        } else if (b0 == 0xED) {
            more = 2;
            high = 0x9F;
        } else if (b0 == 0xF0) {
            more = 3;
            low = 0x90;
        } else if (b0 >= 0xF1 && b0 <= 0xF3) {
            more = 3;
        } else if (b0 == 0xF4) {
            more = 3;
            high = 0x8F;
        } else {
            return false;
        }
        if (i + more >= bytes.size()) {
            return false;
        }
        for (int k = 1; k <= more; ++k) {
            const quint8 bk = byteAt(bytes, i + k);
            if (bk < (k == 1 ? low : 0x80) || bk > (k == 1 ? high : 0xBF)) {
                return false;
            }
        }
        i += more + 1;
    }
    return true;
}

Topic topicOf(quint64 openedAt, const QByteArray& opener, quint64 namedAt, const QByteArray& icon,
              const QByteArray& title, quint64 stateAt, bool closed)
{
    Topic topic;
    topic.openedAt = openedAt;
    if (openedAt != 0 && opener.size() == keyBytes) {
        topic.opener = opener;
    }
    topic.namedAt = namedAt;
    if (namedAt != 0) {
        topic.icon = icon;
        topic.title = title;
    }
    topic.stateAt = stateAt;
    topic.closed = stateAt != 0 && closed;
    return topic;
}

bool Topic::opened() const
{
    return openedAt != 0;
}

bool Topic::named() const
{
    return namedAt != 0;
}

bool Topic::stated() const
{
    return stateAt != 0;
}

bool Topic::operator==(const Topic& other) const
{
    return openedAt == other.openedAt && opener == other.opener && namedAt == other.namedAt
           && icon == other.icon && title == other.title && stateAt == other.stateAt
           && closed == other.closed;
}

bool Topic::operator!=(const Topic& other) const
{
    return !(*this == other);
}

Topic ofEvent(const Event& event, const QByteArray& author)
{
    const QByteArray icon = event.icon.toUtf8();
    const QByteArray title = event.title.toUtf8();
    switch (event.op) {
    case Op::New:
        return topicOf(event.at, author, event.at, icon, title, event.at, false);
    case Op::Edit:
        return topicOf(0, QByteArray(), event.at, icon, title, 0, false);
    case Op::Close:
    case Op::Open:
        break;
    }
    return topicOf(0, QByteArray(), 0, QByteArray(), QByteArray(), event.at, event.op == Op::Close);
}

Topic merge(const Topic& held, const Topic& came)
{
    const Topic& opened = openedNewer(held, came) ? came : held;
    const Topic& named = namedNewer(held, came) ? came : held;
    const Topic& stated = stateNewer(held, came) ? came : held;
    return topicOf(opened.openedAt, opened.opener, named.namedAt, named.icon, named.title,
                   stated.stateAt, stated.closed);
}

Offer offer(Held* held, const QString& id, const Topic& came)
{
    Offer out;
    const auto was = held->constFind(id);
    const bool fresh = was == held->constEnd();
    const Topic merged = fresh ? came : merge(was.value(), came);
    if (!fresh && merged == was.value()) {
        out.outcome = Outcome::Unchanged;
        return out;
    }
    held->insert(id, merged);
    if (fresh && held->size() > limitTopics) {
        QString gone;
        for (auto each = held->constBegin(); each != held->constEnd(); ++each) {
            if (gone.isEmpty() || goesBefore(each.key(), each.value(), gone, held->value(gone))) {
                gone = each.key();
            }
        }
        held->remove(gone);
        if (gone == id) {
            out.outcome = Outcome::Limit;
            return out;
        }
        out.gone = gone;
    }
    out.outcome = Outcome::Taken;
    return out;
}

quint64 writeAt(Op op, const Topic& held, quint64 nowS)
{
    if (op == Op::New) {
        return nowS;
    }
    // One second after the part as it is held, which wraps past 2^64 - 1 as an unsigned time does.
    const quint64 next = (op == Op::Edit ? held.namedAt : held.stateAt) + 1;
    return nowS >= next ? nowS : next;
}

QByteArray record(const QString& id, const Topic& topic)
{
    if (!isTopicId(id)) {
        return QByteArray();
    }
    QByteArray out = QByteArray::fromHex(id.toLatin1());
    appendU64(&out, topic.openedAt);
    out.append(topic.opener);
    appendU64(&out, topic.namedAt);
    out.append(static_cast<char>(topic.icon.size()));
    out.append(topic.icon);
    out.append(static_cast<char>(topic.title.size()));
    out.append(topic.title);
    appendU64(&out, topic.stateAt);
    out.append(static_cast<char>(topic.closed ? 1 : 0));
    return out;
}

bool RecordRead::reads() const
{
    return !id.isEmpty();
}

RecordRead readRecord(const QByteArray& data, int from)
{
    RecordRead read;
    if (from < 0 || data.size() - from < recordFixedSize) {
        read.reason = Reason::Length;
        return read;
    }
    int at = from;
    const QByteArray id = data.mid(at, idBytes);
    at += idBytes;
    const quint64 openedAt = u64At(data, at);
    at += 8;
    const QByteArray opener = data.mid(at, keyBytes);
    at += keyBytes;
    const quint64 namedAt = u64At(data, at);
    at += 8;
    const int iconLength = byteAt(data, at);
    ++at;
    if (data.size() - from < recordFixedSize + iconLength) {
        read.reason = Reason::Length;
        return read;
    }
    const QByteArray icon = data.mid(at, iconLength);
    at += iconLength;
    const int titleLength = byteAt(data, at);
    ++at;
    if (data.size() - from < recordFixedSize + iconLength + titleLength) {
        read.reason = Reason::Length;
        return read;
    }
    const QByteArray title = data.mid(at, titleLength);
    at += titleLength;
    const quint64 stateAt = u64At(data, at);
    at += 8;
    const quint8 closed = byteAt(data, at);
    if (isZero(id)) {
        read.reason = Reason::Id;
    } else if ((openedAt == 0) != isZero(opener)) {
        read.reason = Reason::Opened;
    } else if (namedAt == 0 ? (!icon.isEmpty() || !title.isEmpty())
                            : (titleOf(title).isNull() || !validUtf8(icon)
                               || !iconOk(QString::fromUtf8(icon)))) {
        read.reason = Reason::Named;
    } else if (closed > 1 || (stateAt == 0 && closed == 1)) {
        read.reason = Reason::State;
    } else if (openedAt == 0 && namedAt == 0 && stateAt == 0) {
        read.reason = Reason::Empty;
    } else {
        read.id = QString::fromLatin1(id.toHex());
        read.topic = topicOf(openedAt, opener, namedAt, icon, title, stateAt, closed == 1);
    }
    return read;
}

bool isOurs(const QByteArray& data)
{
    if (data.size() < headSize) {
        return false;
    }
    for (int i = 0; i < GroupModeration::magicSize; ++i) {
        if (byteAt(data, i) != GroupModeration::magic[i]) {
            return false;
        }
    }
    return byteAt(data, GroupModeration::magicSize) == version
           && byteAt(data, GroupModeration::magicSize + 1) == pktTopics;
}

bool PacketRead::reads() const
{
    return kind != 0;
}

PacketRead readPacket(const QByteArray& data)
{
    if (!isOurs(data)) {
        return dropped(Reason::NotThisPacket);
    }
    if (data.size() < headSize + 1) {
        return dropped(Reason::Length);
    }
    const quint8 kind = byteAt(data, headSize);
    if (kind == kindState || kind == kindAsk) {
        if (data.size() != stateSize) {
            return dropped(Reason::Length);
        }
        PacketRead read;
        read.kind = kind;
        read.count = (byteAt(data, headSize + 1) << 8) | byteAt(data, headSize + 2);
        read.digest = data.mid(headSize + 3);
        return read;
    }
    if (kind != kindTopic) {
        return dropped(Reason::Kind);
    }
    if (data.size() < topicFixedSize) {
        return dropped(Reason::Length);
    }
    const int icon = byteAt(data, offsetIconLength);
    if (icon > iconMaxBytes) {
        return dropped(Reason::IconLength);
    }
    if (data.size() < offsetIconLength + 2 + icon) {
        return dropped(Reason::Length);
    }
    const int title = byteAt(data, offsetIconLength + 1 + icon);
    if (title > titleMaxBytes) {
        return dropped(Reason::TitleLength);
    }
    if (data.size() != topicFixedSize + icon + title) {
        return dropped(Reason::Length);
    }
    const RecordRead content = readRecord(data, headSize + 2);
    if (!content.reads()) {
        return dropped(content.reason);
    }
    PacketRead read;
    read.kind = kindTopic;
    read.last = (byteAt(data, headSize + 1) & flagLast) != 0;
    read.id = content.id;
    read.topic = content.topic;
    return read;
}

QByteArray statePacket(quint8 kind, int count, const QByteArray& digest)
{
    QByteArray out = packetHead(kind);
    out.append(static_cast<char>((count >> 8) & 0xFF));
    out.append(static_cast<char>(count & 0xFF));
    out.append(digest);
    return out;
}

QByteArray topicPacket(bool last, const QString& id, const Topic& topic)
{
    QByteArray out = packetHead(kindTopic);
    out.append(static_cast<char>(last ? flagLast : 0));
    out.append(record(id, topic));
    return out;
}

QVector<QByteArray> answerPackets(const Held& held)
{
    QVector<QByteArray> out;
    out.reserve(held.size());
    for (auto each = held.constBegin(); each != held.constEnd(); ++each) {
        out.append(topicPacket(out.size() + 1 == held.size(), each.key(), each.value()));
    }
    return out;
}

QByteArray preimage(const Held& held)
{
    QByteArray out(digestLabel, digestLabelSize);
    for (auto each = held.constBegin(); each != held.constEnd(); ++each) {
        out.append(record(each.key(), each.value()));
    }
    return out;
}

QByteArray digest(const Held& held)
{
    return QCryptographicHash::hash(preimage(held), QCryptographicHash::Sha256);
}

bool Taking::taken() const
{
    return outcome == Outcome::Taken;
}

QString Taking::reasonText() const
{
    return reads ? QStringLiteral("reads:") + reasonName(reason) : reasonName(reason);
}

Taking takeEvent(const EventRead& read, bool privateMessage, bool edit, bool history,
                 bool authorNamed, GroupModeration::Role role, quint64 nowS)
{
    if (!read.isEvent()) {
        return taking(Outcome::NotEvent, read.reason);
    }
    if (privateMessage) {
        return taking(Outcome::Dropped, Reason::Private);
    }
    if (edit) {
        return taking(Outcome::Dropped, Reason::Edit);
    }
    if (history && !authorNamed) {
        return taking(Outcome::Dropped, Reason::Confirmed);
    }
    if (!GroupModeration::isManager(role)) {
        return taking(Outcome::Dropped, Reason::Role);
    }
    if (ahead(read.event.at, nowS)) {
        return taking(Outcome::Dropped, Reason::Future);
    }
    return taking(Outcome::Taken, Reason::None);
}

Taking takePacket(const PacketRead& read, GroupModeration::Role role, quint64 nowS)
{
    if (!GroupModeration::isManager(role)) {
        return taking(Outcome::Dropped, Reason::Role);
    }
    if (!read.reads()) {
        Taking out = taking(Outcome::Dropped, read.reason);
        out.reads = true;
        return out;
    }
    if (read.kind == kindTopic
        && (ahead(read.topic.openedAt, nowS) || ahead(read.topic.namedAt, nowS)
            || ahead(read.topic.stateAt, nowS))) {
        return taking(Outcome::Dropped, Reason::Future);
    }
    return taking(Outcome::Taken, Reason::None);
}

bool sends(GroupModeration::Role ourRole, int held, bool community)
{
    return GroupModeration::isManager(ourRole) && held > 0
           && !(community && ourRole == GroupModeration::Role::Founder);
}

AtJoin atJoin(GroupModeration::Role ourRole, int held, GroupModeration::Role peerRole, bool community)
{
    if (!sends(ourRole, held, community)) {
        return AtJoin::Nothing;
    }
    return peerRole == GroupModeration::Role::Observer ? AtJoin::List : AtJoin::State;
}

qint64 joinDelayMs(qint64 jitterMs)
{
    return joinDelaySeconds * 1000 + qBound<qint64>(0, jitterMs, joinJitterSeconds * 1000);
}

QString Asking::state(const QString& manager, GroupModeration::Role role, const QString& theirs,
                      const QString& ours)
{
    if (!GroupModeration::isManager(role)) {
        return QString();
    }
    if (!askedNow.isEmpty()) {
        waiting.append(qMakePair(manager, theirs));
        return QString();
    }
    return next(manager, theirs, ours);
}

QString Asking::settled(const QString& ours)
{
    askedNow.clear();
    while (!waiting.isEmpty()) {
        const QPair<QString, QString> first = waiting.takeFirst();
        const QString who = next(first.first, first.second, ours);
        if (!who.isEmpty()) {
            return who;
        }
    }
    return QString();
}

QString Asking::asked() const
{
    return askedNow;
}

QString Asking::next(const QString& manager, const QString& theirs, const QString& ours)
{
    if (theirs == ours || asks >= asksPerJoin) {
        return QString();
    }
    ++asks;
    askedNow = manager;
    return manager;
}

bool AnswerPace::answers(const QString& peer, qint64 nowS)
{
    for (int i = answered.size() - 1; i >= 0; --i) {
        if (nowS - answered.at(i).second >= answerPeerSeconds) {
            answered.remove(i);
        }
    }
    if (answered.size() >= answersPerMinute) {
        return false;
    }
    for (const QPair<QString, qint64>& one : answered) {
        if (one.first == peer) {
            return false;
        }
    }
    answered.append(qMakePair(peer, nowS));
    return true;
}

bool answersAsk(GroupModeration::Role ourRole, int held, bool community, bool same,
                AnswerPace* pace, const QString& peer, qint64 nowS)
{
    return sends(ourRole, held, community) && !same && pace != nullptr && pace->answers(peer, nowS);
}

QString fileTopic(const QByteArray& fileId, bool group)
{
    if (!group || fileId.size() != fileIdBytes) {
        return QString();
    }
    int at = -1;
    if (fileId.startsWith(QByteArray(reinterpret_cast<const char*>(topicTag), topicTagSize))) {
        at = topicTagSize;
    } else {
        switch (FileLine::readTag(fileId).kind) {
        case FileLine::Tag::Kind::Album:
            at = (byteAt(fileId, albumFlagsAt) & albumTopicBit) != 0 ? albumTopicAt : -1;
            break;
        case FileLine::Tag::Kind::Forward:
            at = (byteAt(fileId, forwardFlagsAt) & forwardTopicBit) != 0 ? forwardTopicAt : -1;
            break;
        case FileLine::Tag::Kind::Circle:
            at = (byteAt(fileId, circleFlagsAt) & circleTopicBit) != 0 ? circleTopicAt : -1;
            break;
        case FileLine::Tag::Kind::None:
            break;
        }
    }
    if (at < 0) {
        return QString();
    }
    const QByteArray id = fileId.mid(at, idBytes);
    return isZero(id) ? QString() : QString::fromLatin1(id.toHex());
}

QString standsIn(const Message& message)
{
    if (message.isPrivate) {
        return QLatin1String(none);
    }
    switch (message.kind) {
    case MessageKind::Edit:
    case MessageKind::Reaction:
    case MessageKind::Deletion:
        return message.targetStandsIn.isEmpty() ? QLatin1String(general) : message.targetStandsIn;
    case MessageKind::File:
    case MessageKind::Caption:
    case MessageKind::ForwardLine: {
        const QString topic = fileTopic(message.fileId, true);
        return topic.isEmpty() ? QLatin1String(general) : topic;
    }
    case MessageKind::Text:
        break;
    }
    const EventRead event = readEvent(message.text);
    if (event.isEvent()) {
        return event.event.topic;
    }
    if (!message.quotedStandsIn.isEmpty()) {
        return message.quotedStandsIn;
    }
    const BlockRead block = readBlock(message.text);
    return block.topic.isEmpty() ? QLatin1String(general) : block.topic;
}

QStringList rows(const QMap<QString, quint64>& openedAt, const QMap<QString, qint64>& latestMs)
{
    QStringList held = openedAt.keys();
    std::sort(held.begin(), held.end(), [&](const QString& a, const QString& b) {
        const qint64 ta = heldTime(a, openedAt, latestMs);
        const qint64 tb = heldTime(b, openedAt, latestMs);
        return ta != tb ? ta > tb : a < b;
    });
    QStringList others;
    for (auto each = latestMs.constBegin(); each != latestMs.constEnd(); ++each) {
        if (!openedAt.contains(each.key()) && each.key() != QLatin1String(general)) {
            others.append(each.key());
        }
    }
    std::sort(others.begin(), others.end(), [&](const QString& a, const QString& b) {
        const qint64 ta = latestMs.value(a);
        const qint64 tb = latestMs.value(b);
        return ta != tb ? ta > tb : a < b;
    });
    QStringList out{QLatin1String(general)};
    out.append(held);
    out.append(others.mid(0, qBound(0, limitTopics - held.size(), others.size())));
    return out;
}

} // namespace GroupTopics
} // namespace Air
