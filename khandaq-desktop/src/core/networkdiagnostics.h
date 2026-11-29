#pragma once

#include <QByteArray>
#include <QString>
#include <QStringList>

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

    /** KHANDAQ (28.11.2026, C10): a relay such a report lists, and what uses it. */
    struct RelayUse
    {
        Relay relay;
        /** Our node's own connections: the friends' part of the report. */
        bool node = false;
        /** The groups: the part of the report under them. */
        bool groups = false;
    };
    /** The relays of such a report, each once and in its order, with what uses them. */
    static std::vector<RelayUse> relayUses(const QByteArray& report);

    /**
     * KHANDAQ (28.11.2026, C10): one bootstrap pass as Core::bootstrapDht ran it, for "Copy
     * diagnostics": when, of which kind and why, how long it took, and its counts.
     */
    struct PassRecord
    {
        /** When it began: wall clock, milliseconds since the epoch. */
        qint64 wallMs = 0;
        /** It asked the fast set only; every node of the list otherwise. */
        bool fastOnly = false;
        /** What asked for it, as the event log names it: start, offline, manual... */
        QString reason;
        qint64 tookMs = 0;
        /** The UDP bootstraps toxcore took, of those the pass asked for. */
        int udpAccepted = 0;
        int udpTotal = 0;
        /** The relays toxcore took. */
        int relaysAdded = 0;
        /** The relays of our node that were connected when it began. */
        int connected = 0;
        /** The relays whose handshake might still have been on its way when it began. */
        int settling = 0;
        int resting = 0;
        /**
         * KHANDAQ (30.11.2026, C2, docs/NETWORK.md rule 16): how many relays toxcore dropped for
         * stalling when the pass began, and the first 8 digits of the key of each it named; -1 for
         * a pass that asked for no drop, the node being online.
         */
        int dropped = -1;
        QStringList droppedKeys;
    };
    /** The passes "Copy diagnostics" keeps: the last ones, enough to see how they are paced. */
    static constexpr int keptPasses = 12;
    static void recordPass(const PassRecord& pass);
    /** The last keptPasses passes, the oldest first. */
    static std::vector<PassRecord> recentPasses();
    /**
     * KHANDAQ (30.11.2026, C2): what a pass dropped, as its line in the log and in "Copy
     * diagnostics" ends: " dropped=2 dropped_keys=1A2B3C4D,5E6F7A8B", " dropped=0", and nothing for
     * a pass that asked for no drop.
     */
    static QString droppedOf(const PassRecord& pass);

    /** A relay toxcore reports connected, as "Copy diagnostics" says it: never its address. */
    struct DiagnosedRelay
    {
        /** As the node list tiers it ("ru", "other", "hosting"); "unlisted" for a node it lacks. */
        QString tier;
        quint16 port = 0;
        /** One of the fast set of the list. */
        bool fast = false;
        bool node = false;
        bool groups = false;
    };

    /** What "Copy diagnostics" says (diagnosticsReport). */
    struct Diagnostics
    {
        /** Wall clock, milliseconds since the epoch, and the offset of local time from UTC then. */
        qint64 nowWallMs = 0;
        int utcOffsetSeconds = 0;
        QString app;
        QString os;
        QString toxcore;
        QString qt;
        QString sodium;
        /** How long this process has run; -1 when unknown. */
        qint64 uptimeMs = -1;
        /** A TOX_CONNECTION value: none, a TCP relay or direct UDP. */
        int selfConnection = 0;
        /** Wall clock: since when our node is online, or offline; -1 when unknown. */
        qint64 sinceWallMs = -1;
        bool internet = false;
        /** toxcore runs with UDP; with TCP only otherwise. */
        bool udp = true;
        bool ipv6 = true;
        /**
         * KHANDAQ (28.11.2026, rule 7): the network has IPv6 and no route to IPv4, so the passes
         * ask every node on IPv6 (Core::ipv6OnlyPasses).
         */
        bool ipv6Only = false;
        /** The proxy toxcore goes through: "none", "socks5" or "http". */
        QString proxy;
        /**
         * KHANDAQ (28.11.2026, C5): the restricted-network mode, as RestrictedNetworkMode::summary
         * says it.
         */
        QString restricted;
        int reconnectAttempt = 0;
        std::vector<DiagnosedRelay> relays;
        std::vector<PassRecord> passes;
    };
    /** The clock now, and the app, the system and the libraries of this process. */
    static Diagnostics describeApp();
    /**
     * KHANDAQ (28.11.2026, C10): the text "Copy diagnostics" in Settings, Network puts on the
     * clipboard, for support, in the format the three clients share (sections of key=value lines,
     * as NetworkDiagnosticsReport on Android): the app and its versions, the node's state, its
     * transport and proxy, the restricted-network mode, the relays connected with their tier and
     * port, and the last passes with their timings. States and counts only, never an address, a
     * whole key or a name: a relay a pass dropped goes by the first 8 digits of its key, as the
     * logs name keys (C2). Nothing is sent.
     */
    static QString diagnosticsReport(const Diagnostics& now);
    /** A span as the report says it: "45s", "3m10s", "1h02m", "2d03h"; "unknown" when negative. */
    static QString duration(qint64 ms);
};
