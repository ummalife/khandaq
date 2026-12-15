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

#include "src/model/air/airwake.h"

#include <QCryptographicHash>
#include <QMessageAuthenticationCode>
#include <QStringList>

#include <algorithm>

namespace Air {
namespace Wake {

namespace {
constexpr char tokenPrefix[] = "https://push.khandaq.org/toxfcm/fcm.php?";
constexpr char routePrefix[] = "https://push.khandaq.org/wake?";
constexpr int routeLength = 32;
constexpr int tokenMin = 10;
constexpr int tokenMax = 4096;
constexpr int capMin = 16;
constexpr int capMax = 256;
constexpr qint64 dayMs = 24LL * 60 * 60 * 1000;

bool refuse(Refusal* why, Refusal refusal)
{
    if (why) {
        *why = refusal;
    }
    return false;
}

/** Strict UTF-8, as Python's decoder: no overlong form, no surrogate, nothing past U+10FFFF. */
bool isUtf8(const QByteArray& bytes)
{
    int at = 0;
    const int size = bytes.size();
    while (at < size) {
        const auto lead = static_cast<unsigned char>(bytes.at(at));
        int more = 0;
        unsigned int code = 0;
        unsigned int least = 0;
        if (lead < 0x80) {
            ++at;
            continue;
        } else if ((lead & 0xE0) == 0xC0) {
            more = 1;
            code = lead & 0x1F;
            least = 0x80;
        } else if ((lead & 0xF0) == 0xE0) {
            more = 2;
            code = lead & 0x0F;
            least = 0x800;
        } else if ((lead & 0xF8) == 0xF0) {
            more = 3;
            code = lead & 0x07;
            least = 0x10000;
        } else {
            return false;
        }
        for (int i = 1; i <= more; ++i) {
            if (at + i >= size) {
                return false;
            }
            const auto next = static_cast<unsigned char>(bytes.at(at + i));
            if ((next & 0xC0) != 0x80) {
                return false;
            }
            code = (code << 6) | (next & 0x3F);
        }
        if (code < least || code > 0x10FFFF || (code >= 0xD800 && code <= 0xDFFF)) {
            return false;
        }
        at += more + 1;
    }
    return true;
}

bool isLowerHex(QChar c)
{
    return (c >= QLatin1Char('0') && c <= QLatin1Char('9')) || (c >= QLatin1Char('a') && c <= QLatin1Char('f'));
}

bool isBase64Url(QChar c)
{
    return (c >= QLatin1Char('A') && c <= QLatin1Char('Z')) || (c >= QLatin1Char('a') && c <= QLatin1Char('z'))
           || (c >= QLatin1Char('0') && c <= QLatin1Char('9')) || c == QLatin1Char('-') || c == QLatin1Char('_');
}

bool isTokenByte(char c)
{
    return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-'
           || c == ':' || c == '.';
}

int hexValue(char c)
{
    if (c >= '0' && c <= '9') {
        return c - '0';
    }
    if (c >= 'a' && c <= 'f') {
        return c - 'a' + 10;
    }
    if (c >= 'A' && c <= 'F') {
        return c - 'A' + 10;
    }
    return -1;
}

/** The token as the relay reads it, %XX decoded, into out; false for a broken escape or anything outside its set. */
bool tokenOf(const QString& raw, QString* out)
{
    const QByteArray text = raw.toLatin1();
    QByteArray token;
    for (int at = 0; at < text.size(); ++at) {
        char c = text.at(at);
        if (c == '%') {
            if (at + 2 >= text.size()) {
                return false;
            }
            const int high = hexValue(text.at(at + 1));
            const int low = hexValue(text.at(at + 2));
            if (high < 0 || low < 0) {
                return false;
            }
            c = static_cast<char>(high * 16 + low);
            at += 2;
        }
        if (!isTokenByte(c)) {
            return false;
        }
        token.append(c);
    }
    if (token.size() < tokenMin || token.size() > tokenMax) {
        return false;
    }
    *out = QString::fromLatin1(token);
    return true;
}

QByteArray jsonString(const QString& value)
{
    QByteArray out("\"");
    for (const char c : value.toUtf8()) {
        if (c == '"' || c == '\\') {
            out.append('\\').append(c);
        } else if (static_cast<unsigned char>(c) < 0x20) {
            out.append(QStringLiteral("\\u%1").arg(static_cast<int>(c), 4, 16, QLatin1Char('0')).toLatin1());
        } else {
            out.append(c);
        }
    }
    return out.append('"');
}
} // namespace

QString refusalCode(Refusal refusal)
{
    switch (refusal) {
    case Refusal::None:
        return QString();
    case Refusal::Size:
        return QStringLiteral("size");
    case Refusal::Utf8:
        return QStringLiteral("utf8");
    case Refusal::Character:
        return QStringLiteral("character");
    case Refusal::Prefix:
        return QStringLiteral("prefix");
    case Refusal::Query:
        return QStringLiteral("query");
    case Refusal::Twice:
        return QStringLiteral("twice");
    case Refusal::Shape:
        return QStringLiteral("shape");
    case Refusal::Route:
        return QStringLiteral("route");
    case Refusal::Token:
        return QStringLiteral("token");
    case Refusal::Cap:
        return QStringLiteral("cap");
    }
    return QString();
}

bool read(const QByteArray& bytes, Address* out, Refusal* why)
{
    if (why) {
        *why = Refusal::None;
    }
    if (bytes.isEmpty() || bytes.size() > maxAddressBytes) {
        return refuse(why, Refusal::Size);
    }
    if (!isUtf8(bytes)) {
        return refuse(why, Refusal::Utf8);
    }
    for (const char c : bytes) {
        const auto u = static_cast<unsigned char>(c);
        if (u < 0x21 || u > 0x7E || c == '@' || c == '\\' || c == '#') {
            return refuse(why, Refusal::Character);
        }
    }
    const QString text = QString::fromLatin1(bytes);
    Address address;
    if (text.startsWith(QLatin1String(tokenPrefix))) {
        address.route = false;
    } else if (text.startsWith(QLatin1String(routePrefix))) {
        address.route = true;
    } else {
        return refuse(why, Refusal::Prefix);
    }

    QHash<QString, QString> pairs;
    const QString query = text.mid(text.indexOf(QLatin1Char('?')) + 1);
    for (const QString& pair : query.split(QLatin1Char('&'))) {
        const int eq = pair.indexOf(QLatin1Char('='));
        if (eq <= 0) {
            return refuse(why, Refusal::Query);
        }
        const QString name = pair.left(eq);
        if (pairs.contains(name)) {
            return refuse(why, Refusal::Twice);
        }
        pairs.insert(name, pair.mid(eq + 1));
    }

    const QString idName = QStringLiteral("id");
    const QString routeName = QStringLiteral("r");
    if (address.route ? (!pairs.contains(routeName) || pairs.contains(idName))
                      : (!pairs.contains(idName) || pairs.contains(routeName))) {
        return refuse(why, Refusal::Shape);
    }
    if (address.route) {
        const QString route = pairs.value(routeName);
        if (route.size() != routeLength || !std::all_of(route.cbegin(), route.cend(), isLowerHex)) {
            return refuse(why, Refusal::Route);
        }
        address.id = route;
    } else {
        if (!tokenOf(pairs.value(idName), &address.id)) {
            return refuse(why, Refusal::Token);
        }
    }
    const QString capName = QStringLiteral("cap");
    if (pairs.contains(capName)) {
        const QString cap = pairs.value(capName);
        if (cap.size() < capMin || cap.size() > capMax || !std::all_of(cap.cbegin(), cap.cend(), isBase64Url)) {
            return refuse(why, Refusal::Cap);
        }
        address.cap = cap;
    }
    if (out) {
        *out = address;
    }
    return true;
}

QByteArray body(const Address& address, const QString& sender, const Preview& preview)
{
    QByteArray out("{");
    out += address.route ? "\"r\":" : "\"token\":";
    out += jsonString(address.id);
    out += ",\"sender\":" + jsonString(sender);
    if (!address.cap.isEmpty()) {
        out += ",\"cap\":" + jsonString(address.cap);
    }
    if (!preview.isEmpty()) {
        out += ",\"preview\":" + jsonString(preview.sealed);
        out += ",\"pid\":" + jsonString(preview.pid);
    }
    if (preview.ttl > 0) {
        out += ",\"ttl\":" + QByteArray::number(preview.ttl);
    }
    return out + "}";
}

QByteArray signature(const QByteArray& secret, const Address& address, const QString& sender, qint64 ts)
{
    const QByteArray message = (address.id + QLatin1Char('\n') + sender + QLatin1Char('\n') + QString::number(ts))
                                   .toUtf8();
    return QMessageAuthenticationCode::hash(message, secret, QCryptographicHash::Sha256).toHex();
}

Meaning meaningOf(int status)
{
    if (status >= 200 && status <= 299) {
        return Meaning::Through;
    }
    if (status == 429) {
        return Meaning::AddressBackoff;
    }
    if (status == 401 || status == 403) {
        return Meaning::ProfileBackoff;
    }
    if (status == 400 || status == 404 || status == 410) {
        return Meaning::Dead;
    }
    if (status < 0) {
        return Meaning::None;
    }
    return Meaning::Used;
}

QString meaningCode(Meaning meaning)
{
    switch (meaning) {
    case Meaning::Through:
        return QStringLiteral("through");
    case Meaning::Used:
        return QStringLiteral("used");
    case Meaning::AddressBackoff:
        return QStringLiteral("address_backoff");
    case Meaning::ProfileBackoff:
        return QStringLiteral("profile_backoff");
    case Meaning::Dead:
        return QStringLiteral("dead");
    case Meaning::None:
        return QStringLiteral("none");
    }
    return QString();
}

qint64 backoffMs(int strikes)
{
    const int shift = std::min(std::max(strikes, 1) - 1, 20);
    return std::min(backoffFirstMs << shift, backoffMaxMs);
}

qint64 missMs(int misses)
{
    const int shift = std::min(std::max(misses, 1) - 1, 20);
    return std::min(retryMs << shift, backoffMaxMs);
}

int slotToSend(qint64 newestMs, qint64 nowMs, int nextSlot)
{
    const int count = static_cast<int>(slotsMs.size());
    if (nextSlot < 0) {
        nextSlot = 0;
    }
    if (nextSlot >= count) {
        return -1;
    }
    const qint64 age = nowMs - newestMs;
    if (age < slotsMs[static_cast<size_t>(nextSlot)]) {
        return -1;
    }
    int slot = nextSlot;
    while (slot + 1 < count && age >= slotsMs[static_cast<size_t>(slot + 1)]) {
        ++slot;
    }
    return slot;
}

bool usable(bool held, qint64 receivedMs, bool dead, qint64 nowMs)
{
    return held && !dead && nowMs - receivedMs < addressDays * dayMs;
}

void Plan::setNodeOnline(bool online)
{
    node = online;
}

bool Plan::nodeOnline() const
{
    return node;
}

void Plan::addressChanged(const QString& key)
{
    Contact& contact = contacts[key];
    contact.strikes = 0;
    contact.blockedUntilMs = 0;
    contact.misses = 0;
    contact.retryAtMs = 0;
}

void Plan::forget(const QString& key)
{
    contacts.remove(key);
}

qint64 Plan::openEpisode(Contact& contact, const Facts& facts)
{
    const qint64 newest = std::max(facts.waitingMs, facts.callMs);
    if (facts.online || newest == 0) {
        contact.newestMs = 0;
        contact.nextSlot = 0;
        return 0;
    }
    if (newest > contact.newestMs) {
        contact.newestMs = newest;
        contact.nextSlot = 0;
    }
    return newest;
}

QString Plan::next(qint64 nowMs, const QVector<Facts>& facts)
{
    QVector<Facts> sorted = facts;
    std::sort(sorted.begin(), sorted.end(), [](const Facts& a, const Facts& b) { return a.key < b.key; });
    for (const Facts& fact : sorted) {
        Contact& contact = contacts[fact.key];
        if (!openEpisode(contact, fact) || !node || !fact.usable || contact.inFlight) {
            continue;
        }
        if (nowMs < authUntilMs || nowMs < contact.blockedUntilMs || nowMs < contact.retryAtMs) {
            continue;
        }
        const int slot = slotToSend(contact.newestMs, nowMs, contact.nextSlot);
        if (slot < 0) {
            continue;
        }
        if (contact.lastThroughMs >= 0 && nowMs - contact.lastThroughMs < coalesceMs) {
            contact.nextSlot = slot + 1;
            continue;
        }
        contact.inFlight = true;
        // The slot this wake is for; an answer that uses it moves past it.
        contact.nextSlot = slot;
        return fact.key;
    }
    return QString();
}

void Plan::answered(const QString& key, Meaning meaning, qint64 nowMs)
{
    const auto found = contacts.find(key);
    if (found == contacts.end()) {
        return;
    }
    Contact& contact = *found;
    contact.inFlight = false;
    // A wake outside the plan uses no slot (W4); what it says of the address and the profile counts as any (W5, W7).
    const bool outside = contact.outside;
    contact.outside = false;
    if (meaning != Meaning::None) {
        // An answer: the relay is there, the waits of no answer end.
        contact.misses = 0;
        contact.retryAtMs = 0;
    }
    switch (meaning) {
    case Meaning::Through:
        if (!outside) {
            ++contact.nextSlot;
        }
        contact.lastThroughMs = nowMs;
        contact.strikes = 0;
        authStrikes = 0;
        break;
    case Meaning::Used:
        if (!outside) {
            ++contact.nextSlot;
        }
        break;
    case Meaning::AddressBackoff:
        ++contact.strikes;
        contact.blockedUntilMs = nowMs + backoffMs(contact.strikes);
        break;
    case Meaning::ProfileBackoff:
        ++authStrikes;
        authUntilMs = nowMs + backoffMs(authStrikes);
        break;
    case Meaning::Dead:
        // The caller marks the address dead; nothing goes to it until a new one comes.
        break;
    case Meaning::None:
        // The address's, as 429's: a new message waits for it too.
        ++contact.misses;
        contact.retryAtMs = nowMs + missMs(contact.misses);
        break;
    }
}

qint64 Plan::nextCheckMs(qint64 nowMs, const QVector<Facts>& facts) const
{
    qint64 best = -1;
    const int count = static_cast<int>(slotsMs.size());
    for (const Facts& fact : facts) {
        const qint64 newest = std::max(fact.waitingMs, fact.callMs);
        if (fact.online || newest == 0 || !node || !fact.usable) {
            continue;
        }
        const Contact contact = contacts.value(fact.key);
        if (contact.inFlight) {
            continue;
        }
        // What waits now may be newer than what the last check saw: its slots start again.
        const bool fresh = newest > contact.newestMs;
        const qint64 from = fresh ? newest : contact.newestMs;
        const int slot = fresh ? 0 : contact.nextSlot;
        if (slot >= count) {
            continue;
        }
        qint64 at = from + slotsMs[static_cast<size_t>(slot)];
        at = std::max({at, contact.retryAtMs, contact.blockedUntilMs, authUntilMs, nowMs + 1});
        best = best < 0 ? at : std::min(best, at);
    }
    return best;
}

bool Plan::mayWakeOutsideThePlan(const Facts& fact, qint64 nowMs) const
{
    const Contact contact = contacts.value(fact.key);
    return node && fact.usable && !contact.inFlight && nowMs >= authUntilMs && nowMs >= contact.blockedUntilMs
           && nowMs >= contact.retryAtMs;
}

void Plan::beginWakeOutsideThePlan(const QString& key)
{
    Contact& contact = contacts[key];
    contact.inFlight = true;
    contact.outside = true;
}

bool Plan::inFlight(const QString& key) const
{
    return contacts.value(key).inFlight;
}

qint64 Plan::profileBlockedUntil() const
{
    return authUntilMs;
}

} // namespace Wake
} // namespace Air
