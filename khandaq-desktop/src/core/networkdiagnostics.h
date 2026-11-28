#pragma once

#include <QByteArray>
#include <QString>

#include <vector>

class NetworkDiagnostics
{
public:
    /** What the node does now, as the log for support says it: states and counts, no addresses. */
    struct Snapshot
    {
        /** A TOX_CONNECTION value: none, a TCP relay or direct UDP. */
        int selfConnection = 0;
        bool internet = false;
        int relays = 0;
        int directContacts = 0;
    };

    static void logEvent(const QString& event, const QString& detail = QString());
    static QString eventLogSnapshot();
    /**
     * The network part of the log for support: the state of the node, the reconnect attempt and
     * the events logged so far.
     */
    static QString supportReport(const Snapshot& now);

    /** The buffer tox_get_all_tcp_relays of this toxcore fork asks for, cleared to zero bytes. */
    static constexpr int relayReportSize = 60301;
    /**
     * The relays a report of tox_get_all_tcp_relays lists, each once: the connections of friends
     * and of groups to the same relay are one node. The report reads up to its first zero byte.
     */
    static int relayCount(const QByteArray& report);
    /**
     * The relays of the groups in such a report, each once: those every group reaches its members
     * through when it has no direct path to them.
     */
    static int groupRelayCount(const QByteArray& report);

    /** A relay a report lists: its address as toxcore prints it, and its port. */
    struct Relay
    {
        QString host;
        quint16 port = 0;
    };
    /**
     * KHANDAQ (28.11.2026): the relays of the friends' part of such a report, each once and in its
     * order: the ones tox_add_tcp_relay adds, which the groups take theirs from.
     */
    static std::vector<Relay> friendRelays(const QByteArray& report);
};
