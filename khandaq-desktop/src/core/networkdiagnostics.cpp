#include "networkdiagnostics.h"

#include "src/core/reconnectbackoff.h"

#include <QDateTime>
#include <QMutex>
#include <QRegularExpression>
#include <QSet>
#include <QStringList>

namespace {
QMutex logMutex;
QStringList logLines;
constexpr int MAX_LINES = 500;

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

/** The relays of a report, each once and in its order, of the part asked for. */
std::vector<NetworkDiagnostics::Relay> relaysOf(const QByteArray& report, Part part)
{
    // One line per connected relay: "port=%5d ip=%s" (toxcore TCP_connection.c), under the
    // section of friends and again under every group that uses it. An IPv6 address toxcore could
    // not print stands as "<error in ipv6": still a relay. The section of groups runs from its
    // head ("GRP:===") to the end of the report ("END:===", print_all_tcp_relays in Messenger.c).
    static const QRegularExpression relayLine(QStringLiteral("^port=\\s*(\\d+)\\s+ip=(.+)$"));
    const int end = report.indexOf('\0');
    const QString text = QString::fromUtf8(end < 0 ? report : report.left(end));
    std::vector<NetworkDiagnostics::Relay> relays;
    QSet<QString> seen;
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
        if ((part == Part::Groups && !inGroups) || (part == Part::Friends && inGroups)) {
            continue;
        }
        const QRegularExpressionMatch match = relayLine.match(line);
        if (!match.hasMatch()) {
            continue;
        }
        NetworkDiagnostics::Relay relay;
        relay.host = match.captured(2);
        relay.port = static_cast<quint16>(qMin<uint>(match.captured(1).toUInt(), 65535));
        const QString key = relay.host + QLatin1Char(' ') + QString::number(relay.port);
        if (!seen.contains(key)) {
            seen.insert(key);
            relays.push_back(relay);
        }
    }
    return relays;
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
