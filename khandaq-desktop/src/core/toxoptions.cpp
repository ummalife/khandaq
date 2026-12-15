/*
    Copyright © 2019 by The qTox Project Contributors

    This file is part of qTox, a Qt-based graphical interface for Tox.

    qTox is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    qTox is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with qTox.  If not, see <http://www.gnu.org/licenses/>.
*/

#include "toxoptions.h"

#include "src/core/icoresettings.h"
#include "src/core/toxlogger.h"
#include "util/toxcoreerrorparser.h"

#include <tox/tox.h>

#include <QByteArray>
#include <QDebug>
#include <QHostAddress>
#include <QStringList>

namespace {
/** What makeToxOptions says of the proxy, in Qt's log. */
void logToQt(QtMsgType type, const QString& line)
{
    if (type == QtWarningMsg) {
        qWarning().noquote() << line;
    } else {
        qDebug().noquote() << line;
    }
}
} // namespace

ToxOptions::ProxyFault ToxOptions::proxyFault(const QString& address, quint16 port)
{
    const QString host = address.trimmed();
    if (host.isEmpty() || static_cast<uint32_t>(host.toUtf8().size()) > tox_max_hostname_length()) {
        return ProxyFault::Address;
    }
    // A name is passed to toxcore as it is (the desktop takes names); an IP literal no proxy can be at is none.
    const bool bracketed = host.size() > 2 && host.startsWith(QLatin1Char('[')) && host.endsWith(QLatin1Char(']'));
    const QHostAddress literal(bracketed ? host.mid(1, host.size() - 2) : host);
    if (!literal.isNull()
        && (literal == QHostAddress(QHostAddress::AnyIPv4) || literal == QHostAddress(QHostAddress::AnyIPv6)
            || literal.isMulticast())) {
        return ProxyFault::Address;
    }
    return port == 0 ? ProxyFault::Port : ProxyFault::None;
}

QLatin1String ToxOptions::faultName(ProxyFault fault)
{
    switch (fault) {
    case ProxyFault::Address:
        return QLatin1String("address");
    case ProxyFault::Port:
        return QLatin1String("port");
    case ProxyFault::None:
        break;
    }
    return QLatin1String();
}

std::pair<quint16, quint16> ToxOptions::qaUdpPorts(const QString& text)
{
    const QStringList ends = text.split(QLatin1Char('-'));
    if (ends.size() > 2) {
        return {0, 0};
    }
    bool firstOk = false;
    bool lastOk = false;
    const uint first = ends.first().toUInt(&firstOk);
    const uint last = ends.size() == 2 ? ends.last().toUInt(&lastOk) : first;
    if (ends.size() == 1) {
        lastOk = firstOk;
    }
    if (!firstOk || !lastOk || first == 0 || last < first || last > 65535) {
        return {0, 0};
    }
    return {static_cast<quint16>(first), static_cast<quint16>(last)};
}

ToxOptions::ProxyFault ToxOptions::heldFor() const
{
    return held;
}

/**
 * @brief The ToxOptions class wraps the Tox_Options struct and the matching
 *        proxy address data. This is needed to ensure both have equal lifetime and
 *        are correctly deleted.
 */

ToxOptions::ToxOptions(Tox_Options* options_, const QByteArray& proxyAddrData_)
    : options(options_)
    , proxyAddrData(proxyAddrData_)
{}

ToxOptions::~ToxOptions()
{
    tox_options_free(options);
}

ToxOptions::ToxOptions(ToxOptions&& from)
{
    options = from.options;
    proxyAddrData.swap(from.proxyAddrData);
    held = from.held;
    from.options = nullptr;
    from.proxyAddrData.clear();
}

const char* ToxOptions::getProxyAddrData() const
{
    return proxyAddrData.constData();
}

ToxOptions::operator Tox_Options*()
{
    return options;
}

/**
 * @brief Initializes a ToxOptions instance
 * @param savedata Previously saved Tox data
 * @return ToxOptions instance initialized to create Tox instance
 */
std::unique_ptr<ToxOptions> ToxOptions::makeToxOptions(const QByteArray& savedata,
                                                       const ICoreSettings& s, const Log& log)
{
    const Log say = log ? log : Log(&logToQt);
    Tox_Err_Options_New err;
    Tox_Options* tox_opts = tox_options_new(&err);

    if (!PARSE_ERR(err) || !tox_opts) {
        qWarning() << "Failed to create Tox_Options";
        return {};
    }

    // need to init proxyAddr here, because we need it to construct ToxOptions
    const QString proxyAddr = s.getProxyAddr();

    auto toxOptions = std::unique_ptr<ToxOptions>(new ToxOptions(tox_opts, proxyAddr.toUtf8()));
    // register log first, to get messages as early as possible
    tox_options_set_log_callback(*toxOptions, ToxLogger::onLogMessage);

    // savedata
    tox_options_set_savedata_type(*toxOptions, savedata.isNull() ? TOX_SAVEDATA_TYPE_NONE
                                                                 : TOX_SAVEDATA_TYPE_TOX_SAVE);
    tox_options_set_savedata_data(*toxOptions, reinterpret_cast<const uint8_t*>(savedata.data()),
                                  savedata.size());

    // IPv6 needed for LAN discovery, but can crash some weird routers. On by default, can be
    // disabled in options.
    const bool enableIPv6 = s.getEnableIPv6();
    bool forceTCP = s.getForceTCP();
    // LAN requiring UDP is a toxcore limitation, ideally wouldn't be related
    bool enableLanDiscovery = s.getEnableLanDiscovery() && !forceTCP;
    ICoreSettings::ProxyType proxyType = s.getProxyType();
    quint16 proxyPort = s.getProxyPort();

    if (!enableLanDiscovery) {
        qWarning() << "Core starting without LAN discovery. Peers can only be found through DHT.";
    }
    if (enableIPv6) {
        qDebug() << "Core starting with IPv6 enabled";
    } else if (enableLanDiscovery) {
        qWarning() << "Core starting with IPv6 disabled. LAN discovery may not work properly.";
    }

    // No proxy by default
    tox_options_set_proxy_type(*toxOptions, TOX_PROXY_TYPE_NONE);
    tox_options_set_proxy_host(*toxOptions, nullptr);
    tox_options_set_proxy_port(*toxOptions, 0);

    if (proxyType != ICoreSettings::ProxyType::ptNone) {
        // KHANDAQ (28.11.2026, review of desktop wave 1): the log names the kind of the proxy
        // alone, never its address, which may be the person's own server.
        const char* const proxyKind =
            proxyType == ICoreSettings::ProxyType::ptSOCKS5 ? "SOCKS5" : "HTTP";
        const ProxyFault fault = proxyFault(proxyAddr, proxyPort);
        if (fault != ProxyFault::None) {
            // KHANDAQ (NET-02, docs/NETWORK.md rules 47, 48 and 51): a proxy switched on that cannot be used holds
            // the network, never a direct connection: no UDP, no LAN discovery, no hole punching, and the core runs
            // no loop and no pass (Core::networkHeldFor). toxcore before this went direct, UDP as set.
            toxOptions->held = fault;
            say(QtWarningMsg, QStringLiteral("network held: the %1 proxy cannot be used (%2)")
                                  .arg(QLatin1String(proxyKind), faultName(fault)));
            forceTCP = true;
            enableLanDiscovery = false;
        } else {
            say(QtDebugMsg, QStringLiteral("Using a %1 proxy").arg(QLatin1String(proxyKind)));
            // protection against changings in Tox_Proxy_Type enum
            if (proxyType == ICoreSettings::ProxyType::ptSOCKS5) {
                tox_options_set_proxy_type(*toxOptions, TOX_PROXY_TYPE_SOCKS5);
            } else if (proxyType == ICoreSettings::ProxyType::ptHTTP) {
                tox_options_set_proxy_type(*toxOptions, TOX_PROXY_TYPE_HTTP);
            }

            tox_options_set_proxy_host(*toxOptions, toxOptions->getProxyAddrData());
            tox_options_set_proxy_port(*toxOptions, proxyPort);

            if (!forceTCP) {
                say(QtDebugMsg, QStringLiteral("Proxy and UDP enabled. This is a security risk. "
                                               "Forcing TCP only."));
                forceTCP = true;
            }
        }
    }

    // network options
    tox_options_set_udp_enabled(*toxOptions, !forceTCP);
    tox_options_set_ipv6_enabled(*toxOptions, enableIPv6);
    tox_options_set_local_discovery_enabled(*toxOptions, enableLanDiscovery);
    // Hole punching is UDP's: off with it, and so while the network is held.
    tox_options_set_hole_punching_enabled(*toxOptions, !forceTCP);
    tox_options_set_dht_announcements_enabled(*toxOptions, true);
    tox_options_set_start_port(*toxOptions, 0);
    tox_options_set_end_port(*toxOptions, 0);
#ifndef NDEBUG
    // KHANDAQ (hand passes, 15.12.2026): the UDP ports of a walk's instance; a Release build never
    // reads them.
    const std::pair<quint16, quint16> qaPorts =
        qaUdpPorts(qEnvironmentVariable(toxQaUdpPortsVariable));
    if (qaPorts.first != 0) {
        tox_options_set_start_port(*toxOptions, qaPorts.first);
        tox_options_set_end_port(*toxOptions, qaPorts.second);
        say(QtInfoMsg, QStringLiteral("A Debug build on the UDP ports of %1: %2-%3")
                           .arg(QLatin1String(toxQaUdpPortsVariable))
                           .arg(qaPorts.first)
                           .arg(qaPorts.second));
    }
#endif

    return toxOptions;
}

bool ToxOptions::getIPv6Enabled() const
{
    return tox_options_get_ipv6_enabled(options);
}

void ToxOptions::setIPv6Enabled(bool enabled)
{
    tox_options_set_ipv6_enabled(options, enabled);
}
