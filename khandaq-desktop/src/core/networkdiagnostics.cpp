#include "networkdiagnostics.h"

#include "src/core/reconnectbackoff.h"

#include <QDateTime>
#include <QHash>
#include <QMutex>
#include <QRegularExpression>
#include <QSet>
#include <QStringList>
#include <QSysInfo>

#include <sodium.h>
#include <tox/tox.h>

constexpr int NetworkDiagnostics::keptPasses;

namespace {
QMutex logMutex;
QStringList logLines;
constexpr int MAX_LINES = 500;
QMutex passMutex;
std::vector<NetworkDiagnostics::PassRecord> keptPassRecords;
/** When this process began, near enough: when the statics of the app were made. */
const qint64 processStartWallMs = QDateTime::currentMSecsSinceEpoch();

void appendLine(const QString& line)
{
    QMutexLocker lock(&logMutex);
    logLines.append(line);
    while (logLines.size() > MAX_LINES) {
        logLines.removeFirst();
    }
}

QString connectionName(int selfConnection)
{
    // TOX_CONNECTION_NONE, TOX_CONNECTION_TCP and TOX_CONNECTION_UDP.
    switch (selfConnection) {
    case 1:
        return QStringLiteral("tcp");
    case 2:
        return QStringLiteral("udp");
    default:
        return QStringLiteral("none");
    }
}
} // namespace

void NetworkDiagnostics::logEvent(const QString& event, const QString& detail)
{
    const QString line = QDateTime::currentDateTime().toString(Qt::ISODateWithMs)
        + " [" + event + "] " + detail;
    appendLine(line);
}

QString NetworkDiagnostics::eventLogSnapshot()
{
    QMutexLocker lock(&logMutex);
    return logLines.join('\n');
}

QString NetworkDiagnostics::supportReport(const Snapshot& now)
{
    QString out = QStringLiteral("--- network ---\n");
    out += QStringLiteral("self_connection=") + connectionName(now.selfConnection) + QLatin1Char('\n');
    out += QStringLiteral("internet=")
           + (now.internet ? QStringLiteral("yes") : QStringLiteral("no")) + QLatin1Char('\n');
    out += QStringLiteral("relays=") + QString::number(now.relays) + QLatin1Char('\n');
    out +=
        QStringLiteral("direct_contacts=") + QString::number(now.directContacts) + QLatin1Char('\n');
    out += QStringLiteral("reconnect_attempt=")
           + QString::number(ReconnectBackoff::instance().currentAttempt()) + QLatin1Char('\n');
    out += QStringLiteral("--- network events ---\n");
    const QString events = eventLogSnapshot();
    out += events.isEmpty() ? QStringLiteral("(none)") : events;
    out += QLatin1Char('\n');
    return out;
}

namespace {
enum class Part
{
    All,
    Friends,
    Groups,
};

/** A relay line of a report, and whether it stands in the part of the groups. */
struct RelayLine
{
    NetworkDiagnostics::Relay relay;
    bool inGroups = false;
};

/** Every relay line of a report, in its order: a relay can stand in it more than once. */
std::vector<RelayLine> relayLines(const QByteArray& report)
{
    // One line per connected relay: "port=%5d ip=%s" (toxcore TCP_connection.c), under the
    // section of friends and again under every group that uses it. An IPv6 address toxcore could
    // not print stands as "<error in ipv6": still a relay. The section of groups runs from its
    // head ("GRP:===") to the end of the report ("END:===", print_all_tcp_relays in Messenger.c).
    static const QRegularExpression relayLine(QStringLiteral("^port=\\s*(\\d+)\\s+ip=(.+)$"));
    const int end = report.indexOf('\0');
    const QString text = QString::fromUtf8(end < 0 ? report : report.left(end));
    std::vector<RelayLine> lines;
    bool inGroups = false;
    for (const QString& rawLine : text.split(QLatin1Char('\n'))) {
        const QString line = rawLine.trimmed();
        if (line.startsWith(QLatin1String("GRP:="))) {
            inGroups = true;
            continue;
        }
        if (line.startsWith(QLatin1String("FRS:=")) || line.startsWith(QLatin1String("END:"))) {
            inGroups = false;
            continue;
        }
        const QRegularExpressionMatch match = relayLine.match(line);
        if (!match.hasMatch()) {
            continue;
        }
        RelayLine found;
        found.relay.host = match.captured(2);
        found.relay.port = static_cast<quint16>(qMin<uint>(match.captured(1).toUInt(), 65535));
        found.inGroups = inGroups;
        lines.push_back(found);
    }
    return lines;
}

/** A relay is one host on one port. */
QString relayKey(const NetworkDiagnostics::Relay& relay)
{
    return relay.host + QLatin1Char(' ') + QString::number(relay.port);
}

/** The relays of a report, each once and in its order, of the part asked for. */
std::vector<NetworkDiagnostics::Relay> relaysOf(const QByteArray& report, Part part)
{
    std::vector<NetworkDiagnostics::Relay> relays;
    QSet<QString> seen;
    for (const RelayLine& line : relayLines(report)) {
        if ((part == Part::Groups && !line.inGroups) || (part == Part::Friends && line.inGroups)) {
            continue;
        }
        const QString key = relayKey(line.relay);
        if (!seen.contains(key)) {
            seen.insert(key);
            relays.push_back(line.relay);
        }
    }
    return relays;
}

/** A value of the diagnostics on one line, whatever a library or the system wrote. */
QString oneLine(const QString& value)
{
    QString line = value.trimmed();
    if (line.isEmpty()) {
        return QStringLiteral("unknown");
    }
    line.replace(QLatin1Char('\n'), QLatin1Char(' '));
    line.replace(QLatin1Char('\r'), QLatin1Char(' '));
    return line;
}

void addLine(QString* out, const char* key, const QString& value)
{
    *out += QLatin1String(key) + QLatin1Char('=') + oneLine(value) + QLatin1Char('\n');
}

QString yesNo(bool value)
{
    return value ? QStringLiteral("yes") : QStringLiteral("no");
}

/** Two digits, as in "3m05s". */
QString twoDigits(qint64 value)
{
    return QStringLiteral("%1").arg(value, 2, 10, QLatin1Char('0'));
}

/** "+0300", "-0430": the offset of local time from UTC. */
QString offsetText(int seconds)
{
    const int minutes = qAbs(seconds) / 60;
    return (seconds < 0 ? QStringLiteral("-") : QStringLiteral("+")) + twoDigits(minutes / 60)
           + twoDigits(minutes % 60);
}
} // namespace

int NetworkDiagnostics::relayCount(const QByteArray& report)
{
    return static_cast<int>(relaysOf(report, Part::All).size());
}

int NetworkDiagnostics::groupRelayCount(const QByteArray& report)
{
    return static_cast<int>(relaysOf(report, Part::Groups).size());
}

std::vector<NetworkDiagnostics::Relay> NetworkDiagnostics::friendRelays(const QByteArray& report)
{
    return relaysOf(report, Part::Friends);
}

std::vector<NetworkDiagnostics::RelayUse> NetworkDiagnostics::relayUses(const QByteArray& report)
{
    std::vector<RelayUse> uses;
    QHash<QString, size_t> byKey;
    for (const RelayLine& line : relayLines(report)) {
        const QString key = relayKey(line.relay);
        auto found = byKey.constFind(key);
        if (found == byKey.constEnd()) {
            found = byKey.insert(key, uses.size());
            RelayUse use;
            use.relay = line.relay;
            uses.push_back(use);
        }
        RelayUse& use = uses[found.value()];
        (line.inGroups ? use.groups : use.node) = true;
    }
    return uses;
}

void NetworkDiagnostics::recordPass(const PassRecord& pass)
{
    QMutexLocker lock(&passMutex);
    keptPassRecords.push_back(pass);
    if (keptPassRecords.size() > static_cast<size_t>(keptPasses)) {
        keptPassRecords.erase(keptPassRecords.begin(),
                              keptPassRecords.end() - static_cast<std::ptrdiff_t>(keptPasses));
    }
}

std::vector<NetworkDiagnostics::PassRecord> NetworkDiagnostics::recentPasses()
{
    QMutexLocker lock(&passMutex);
    return keptPassRecords;
}

QString NetworkDiagnostics::droppedOf(const PassRecord& pass)
{
    if (pass.dropped < 0) {
        return QString();
    }
    QString said = QStringLiteral(" dropped=") + QString::number(pass.dropped);
    if (!pass.droppedKeys.isEmpty()) {
        said += QStringLiteral(" dropped_keys=") + pass.droppedKeys.join(QLatin1Char(','));
    }
    return said;
}

NetworkDiagnostics::Diagnostics NetworkDiagnostics::describeApp()
{
    Diagnostics now;
    const QDateTime local = QDateTime::currentDateTime();
    now.nowWallMs = local.toMSecsSinceEpoch();
    now.utcOffsetSeconds = local.offsetFromUtc();
    now.app = QStringLiteral(GIT_DESCRIBE) + QStringLiteral(" (")
              + QStringLiteral(GIT_VERSION).left(12) + QLatin1Char(')');
    now.os = QSysInfo::prettyProductName() + QStringLiteral(" (") + QSysInfo::kernelType()
             + QLatin1Char(' ') + QSysInfo::kernelVersion() + QStringLiteral(", ")
             + QSysInfo::currentCpuArchitecture() + QLatin1Char(')');
    now.toxcore = QStringLiteral("%1.%2.%3")
                      .arg(tox_version_major())
                      .arg(tox_version_minor())
                      .arg(tox_version_patch());
    now.qt = QString::fromLatin1(qVersion());
    now.sodium = QString::fromLatin1(sodium_version_string());
    now.uptimeMs = now.nowWallMs - processStartWallMs;
    return now;
}

QString NetworkDiagnostics::diagnosticsReport(const Diagnostics& now)
{
    const auto local = [&now](qint64 wallMs) {
        return QDateTime::fromMSecsSinceEpoch(wallMs, Qt::OffsetFromUTC, now.utcOffsetSeconds);
    };
    QString out = QStringLiteral("--- khandaq network diagnostics ---\n");
    addLine(&out, "time",
            local(now.nowWallMs).toString(QStringLiteral("yyyy-MM-dd HH:mm:ss "))
                + offsetText(now.utcOffsetSeconds));
    addLine(&out, "app", now.app);
    addLine(&out, "os", now.os);
    out += QStringLiteral("toxcore=") + oneLine(now.toxcore) + QStringLiteral(" qt=")
           + oneLine(now.qt) + QStringLiteral(" sodium=") + oneLine(now.sodium) + QLatin1Char('\n');
    addLine(&out, "uptime", duration(now.uptimeMs));

    out += QStringLiteral("--- network ---\n");
    addLine(&out, "self_connection", connectionName(now.selfConnection));
    addLine(&out, now.selfConnection == 0 ? "offline_for" : "online_for",
            now.sinceWallMs >= 0 ? duration(now.nowWallMs - now.sinceWallMs)
                                 : QStringLiteral("since start"));
    addLine(&out, "internet", yesNo(now.internet));
    addLine(&out, "transport", now.udp ? QStringLiteral("udp") : QStringLiteral("tcp_only"));
    addLine(&out, "ipv6", yesNo(now.ipv6));
    addLine(&out, "ipv6_only", yesNo(now.ipv6Only));
    addLine(&out, "proxy", now.proxy);
    addLine(&out, "restricted", now.restricted);
    addLine(&out, "reconnect_attempt", QString::number(now.reconnectAttempt));

    out += QStringLiteral("--- relays ---\n");
    addLine(&out, "relays", QString::number(now.relays.size()));
    for (const DiagnosedRelay& relay : now.relays) {
        const QString use = relay.node ? (relay.groups ? QStringLiteral("node+groups")
                                                       : QStringLiteral("node"))
                                       : QStringLiteral("groups");
        out += QStringLiteral("relay tier=") + oneLine(relay.tier) + QStringLiteral(" port=")
               + QString::number(relay.port) + QStringLiteral(" fast=") + yesNo(relay.fast)
               + QStringLiteral(" use=") + use + QLatin1Char('\n');
    }

    out += QStringLiteral("--- passes, the last %1 ---\n").arg(now.passes.size());
    qint64 previousMs = -1;
    for (const PassRecord& pass : now.passes) {
        out += QStringLiteral("pass=") + local(pass.wallMs).toString(QStringLiteral("HH:mm:ss"))
               + QStringLiteral(" gap=")
               + (previousMs < 0 ? QStringLiteral("-") : duration(pass.wallMs - previousMs))
               + QStringLiteral(" kind=")
               + (pass.fastOnly ? QStringLiteral("fast") : QStringLiteral("full"))
               + QStringLiteral(" reason=") + oneLine(pass.reason) + QStringLiteral(" took_ms=")
               + QString::number(pass.tookMs) + QStringLiteral(" udp=")
               + QString::number(pass.udpAccepted) + QLatin1Char('/')
               + QString::number(pass.udpTotal) + QStringLiteral(" relays_added=")
               + QString::number(pass.relaysAdded) + QStringLiteral(" connected=")
               + QString::number(pass.connected) + QStringLiteral(" settling=")
               + QString::number(pass.settling) + QStringLiteral(" resting=")
               + QString::number(pass.resting) + droppedOf(pass) + QLatin1Char('\n');
        previousMs = pass.wallMs;
    }
    return out;
}

QString NetworkDiagnostics::duration(qint64 ms)
{
    if (ms < 0) {
        return QStringLiteral("unknown");
    }
    const qint64 s = ms / 1000;
    if (s < 60) {
        return QString::number(s) + QLatin1Char('s');
    }
    if (s < 3600) {
        return QString::number(s / 60) + QLatin1Char('m') + twoDigits(s % 60) + QLatin1Char('s');
    }
    if (s < 86400) {
        return QString::number(s / 3600) + QLatin1Char('h') + twoDigits((s / 60) % 60)
               + QLatin1Char('m');
    }
    return QString::number(s / 86400) + QLatin1Char('d') + twoDigits((s / 3600) % 24)
           + QLatin1Char('h');
}
