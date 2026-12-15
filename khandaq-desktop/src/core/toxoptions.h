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

#pragma once

#include <QByteArray>
#include <QString>
#include <QtGlobal>

#include <functional>
#include <memory>
#include <utility>

class ICoreSettings;
struct Tox_Options;

/**
 * KHANDAQ (hand passes, 15.12.2026): a Debug build takes its UDP ports from this variable, "PORT"
 * or "FIRST-LAST": a walk's instance out of toxcore's own 33445-33545, where a person's own client
 * on the same computer may listen, on the ports a walk's emulator sends to. A Release build never
 * reads it.
 */
constexpr char toxQaUdpPortsVariable[] = "KHANDAQ_QA_UDP_PORTS";

class ToxOptions
{
public:
    /**
     * KHANDAQ (29.11.2026): where makeToxOptions says what it makes of the proxy: Qt's log, unless
     * a test takes the lines, whatever QT_LOGGING_RULES would let through.
     */
    using Log = std::function<void(QtMsgType type, const QString& line)>;
    /**
     * KHANDAQ (NET-02, docs/NETWORK.md rule 47): the field that makes a proxy switched on unusable, if any. A proxy
     * that is usable but does not answer is not one of them: toxcore then talks to it and nothing else.
     */
    enum class ProxyFault
    {
        None,
        /** Empty, longer than toxcore takes, the unspecified address or a multicast one. */
        Address,
        /** Not from 1 to 65535. */
        Port,
    };

    /** Rule 47 for a proxy whose switch is on: the address first, as the phones refuse them. */
    static ProxyFault proxyFault(const QString& address, quint16 port);
    /** "address" or "port", the word of the log and of "Copy diagnostics"; empty for None. */
    static QLatin1String faultName(ProxyFault fault);
    /**
     * The first and the last UDP port the text of toxQaUdpPortsVariable names; {0, 0}, toxcore's
     * own range, otherwise.
     */
    static std::pair<quint16, quint16> qaUdpPorts(const QString& text);

    ~ToxOptions();
    ToxOptions(ToxOptions&& from);
    operator Tox_Options*();
    const char* getProxyAddrData() const;
    static std::unique_ptr<ToxOptions> makeToxOptions(const QByteArray& savedata,
                                                      const ICoreSettings& s,
                                                      const Log& log = Log());
    bool getIPv6Enabled() const;
    void setIPv6Enabled(bool enabled);
    /**
     * KHANDAQ (NET-02, docs/NETWORK.md rule 48): the proxy switched on cannot be used, so these options give toxcore
     * no UDP, no LAN discovery, no hole punching and no proxy, and the core holds its network: Core::networkHeldFor.
     */
    ProxyFault heldFor() const;

private:
    ToxOptions(Tox_Options* options_, const QByteArray& proxyAddrData_);

private:
    Tox_Options* options = nullptr;
    QByteArray proxyAddrData;
    ProxyFault held = ProxyFault::None;
};
