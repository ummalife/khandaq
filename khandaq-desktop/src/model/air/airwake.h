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
#include <QSet>
#include <QString>
#include <QVector>

#include <array>

namespace Air {
/**
 * KHANDAQ (NOT-03, docs/WAKE.md): waking the phone of a contact who is offline through the push relay. What a
 * contact's address is, what a wake sends, what an answer means and when a wake is due: the rules of the contract,
 * with no network and no clock of their own (tools/wake/wake_vectors.json holds the cases).
 */
namespace Wake {

/** The lossless packet that carries a contact's address: its id, then the URL in UTF-8. */
constexpr unsigned char packetId = 181;
/** The longest URL a packet carries (TOX_MAX_CUSTOM_PACKET_SIZE less its id). */
constexpr int maxAddressBytes = 1372;
constexpr char relayBase[] = "https://push.khandaq.org";
constexpr char wakePath[] = "/wake";
/** The phones' agent, so that the relay's log does not tell a computer from a phone. */
constexpr char userAgent[] = "Mozilla/5.0 (Windows NT 6.1; rv:60.0) Gecko/20100101 Firefox/60.0";

/** W4: when a wake is due, counted from the newest thing that waits (Android's slots, the first at once). */
constexpr std::array<qint64, 10> slotsMs{{0,         45000,    120000,    300000,    720000,
                                         1800000, 3600000, 7200000, 14400000, 21600000}};
/** W5: a wake that got through this recently makes another useless; the relay coalesces them. */
constexpr qint64 coalesceMs = 45000;
/** W7: no answer came; the same slot again after this, doubling at each one in a row, at most backoffMaxMs. */
constexpr qint64 retryMs = 60000;
constexpr qint64 backoffFirstMs = 60000;
constexpr qint64 backoffMaxMs = 7200000;
/** An address the contact did not send again for this long names a route the relay has dropped. */
constexpr qint64 addressDays = 180;

/** Why the bytes of a packet 181 are not an address (section 2 of the contract), in the order they are checked. */
enum class Refusal
{
    None,
    Size,
    Utf8,
    Character,
    Prefix,
    Query,
    Twice,
    Shape,
    Route,
    Token,
    Cap
};

/** The code of a refusal in the vectors and the log ("size", "prefix"...); nothing of the address itself. */
QString refusalCode(Refusal refusal);

struct Address
{
    /** A route id of the relay, or the push token of the device (until the phones publish routes). */
    bool route = false;
    /** The route id, or the token as the relay reads it (percent-escapes decoded). */
    QString id;
    /** The capability the contact gave us, or empty. */
    QString cap;

    bool operator==(const Address& other) const
    {
        return route == other.route && id == other.id && cap == other.cap;
    }
};

/** Whether the bytes after the id of a packet 181 are an address: then it is in out; why says it when not. */
bool read(const QByteArray& bytes, Address* out = nullptr, Refusal* why = nullptr);

/**
 * What a wake says of its event (docs/PUSH_PREVIEWS.md): the preview sealed for the contact's phone and the relay's
 * event id, both or neither (Air::PushPreview makes them).
 */
struct Preview
{
    QString sealed;
    QString pid;
    /** W10: how long the push services keep a call's wake, in seconds (section 4); 0 for any other wake. */
    int ttl = 0;

    bool isEmpty() const
    {
        return sealed.isEmpty() || pid.isEmpty();
    }
};

/** W10: what a call's wake asks the push services to keep it for, in seconds (section 4). */
constexpr int callTtlSeconds = 3600;

/**
 * The JSON body of POST /wake: the route or the token, our key, the capability, a preview with its event id when
 * there is one, and last the lifetime of a call's wake; nothing else.
 */
QByteArray body(const Address& address, const QString& sender, const Preview& preview = Preview());

/** The relay's signature: lowercase hex HMAC-SHA256 of "id \n sender \n ts" under the build's secret. */
QByteArray signature(const QByteArray& secret, const Address& address, const QString& sender, qint64 ts);

/** What an answer of the relay means (W7); status -1 when none came. */
enum class Meaning
{
    Through,
    Used,
    AddressBackoff,
    ProfileBackoff,
    Dead,
    None
};

Meaning meaningOf(int status);
QString meaningCode(Meaning meaning);

/** 1 min for the first refusal, doubling, at most 2 h (Android's WakePlan.backoffMs). */
qint64 backoffMs(int strikes);

/**
 * W7: how long the address waits after no answer, counting those in a row: 1 min, doubling, at most 2 h. A relay out
 * of reach for hours (blocked where the user is) is not asked once a minute for every contact that waits.
 */
qint64 missMs(int misses);

/** The last slot reached since newestMs, never one missed before it; -1 for none (Android's slotToSend). */
int slotToSend(qint64 newestMs, qint64 nowMs, int nextSlot);

/** Whether an address held is one a wake may go to now: not dead, and sent again within addressDays. */
bool usable(bool held, qint64 receivedMs, bool dead, qint64 nowMs);

/**
 * When the contacts of one profile are woken (section 3 of the contract). It keeps only what the schedule needs in
 * memory; what waits, who is online and the addresses are asked at every check, as facts.
 */
class Plan
{
public:
    struct Facts
    {
        QString key;
        bool online = false;
        /** The newest message of ours that waits for them (ms since the epoch), 0 for none. */
        qint64 waitingMs = 0;
        /** Wait and call runs for them since (ms), 0 for not. */
        qint64 callMs = 0;
        /** usable() of their address now. */
        bool usable = false;
    };

    void setNodeOnline(bool online);
    bool nodeOnline() const;
    /** A new address of theirs: a backoff of the old one is gone. */
    void addressChanged(const QString& key);
    /** The contact is gone. */
    void forget(const QString& key);

    /**
     * The contact to wake now, the first by key of those due; it is in flight until answered. A slot reached inside
     * coalesceMs of the last wake that got through is used without a wake. Empty: nobody.
     */
    QString next(qint64 nowMs, const QVector<Facts>& facts);
    /** The answer of the wake of key. */
    void answered(const QString& key, Meaning meaning, qint64 nowMs);
    /**
     * Whether a wake outside the plan (a reaction, a group's message, a file that waits) may go to the contact of fact
     * now: our node online, a usable address, no backoff of the address or of the profile, no wait after no answer, and
     * no wake of theirs in flight.
     */
    bool mayWakeOutsideThePlan(const Facts& fact, qint64 nowMs) const;
    /** Such a wake goes: it is in flight (W8) until answered, which moves no slot for it but keeps W5 and W7. */
    void beginWakeOutsideThePlan(const QString& key);
    /** When a check could next wake somebody, -1 for not until something changes. */
    qint64 nextCheckMs(qint64 nowMs, const QVector<Facts>& facts) const;
    bool inFlight(const QString& key) const;
    /** Until when the relay's refusal of our signature holds every wake (W7). */
    qint64 profileBlockedUntil() const;

private:
    struct Contact
    {
        qint64 newestMs = 0;
        int nextSlot = 0;
        qint64 lastThroughMs = -1;
        // The address's waits (W7): a new message does not end them; an answer or a new packet 181 does.
        int strikes = 0;
        qint64 blockedUntilMs = 0;
        /** No answer, in a row. */
        int misses = 0;
        qint64 retryAtMs = 0;
        bool inFlight = false;
        /** The wake in flight is outside the plan: its answer moves no slot. */
        bool outside = false;
    };

    /** The newest thing that waits for them, or 0 when their schedule ends (W6). */
    qint64 openEpisode(Contact& contact, const Facts& facts);

    QHash<QString, Contact> contacts;
    bool node = false;
    int authStrikes = 0;
    qint64 authUntilMs = 0;
};

} // namespace Wake
} // namespace Air
