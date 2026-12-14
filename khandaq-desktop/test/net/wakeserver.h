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
#include <QHostAddress>
#include <QList>
#include <QTcpServer>
#include <QTcpSocket>
#include <QUrl>

#include <memory>

/**
 * KHANDAQ (NOT-03): a relay of the tests over plain HTTP on 127.0.0.1 (the TLS of a wake is tested against
 * wake_tls_server.py): it keeps every request it got and answers each with one status, or never (silent), or, as a
 * proxy, takes a CONNECT and closes.
 */
class WakeServer
{
public:
    struct Request
    {
        QByteArray line;
        QHash<QByteArray, QByteArray> headers;
        QByteArray body;

        QByteArray header(const char* name) const
        {
            return headers.value(QByteArray(name));
        }
        bool has(const char* name) const
        {
            return headers.contains(QByteArray(name));
        }
    };

    WakeServer()
    {
        server.listen(QHostAddress::LocalHost, 0);
        QObject::connect(&server, &QTcpServer::newConnection, &server, [this] { accept(); });
    }

    ~WakeServer()
    {
        for (QTcpSocket* const socket : server.findChildren<QTcpSocket*>()) {
            socket->disconnect(&server);
        }
    }

    quint16 port() const
    {
        return server.serverPort();
    }

    QUrl url(const QString& path) const
    {
        return QUrl(QStringLiteral("http://127.0.0.1:%1%2").arg(server.serverPort()).arg(path));
    }

    int status = 200;
    QByteArray body = QByteArray("{\"success\":1}");
    QByteArray extraHeaders;
    bool silent = false;
    bool closeOnConnect = false;
    /** The length the headers announce, when it is not the body's; -1: the body's. */
    qint64 announced = -1;
    /** The connection stays open after the body. */
    bool holdOpen = false;
    QList<Request> requests;

private:
    void accept()
    {
        while (QTcpSocket* const socket = server.nextPendingConnection()) {
            auto buffer = std::make_shared<QByteArray>();
            QObject::connect(socket, &QTcpSocket::readyRead, &server, [this, socket, buffer] {
                *buffer += socket->readAll();
                serve(socket, *buffer);
            });
            QObject::connect(socket, &QTcpSocket::disconnected, socket, &QObject::deleteLater);
        }
    }

    void serve(QTcpSocket* socket, QByteArray& buffer)
    {
        const int end = buffer.indexOf("\r\n\r\n");
        if (end < 0) {
            return;
        }
        Request request;
        const QList<QByteArray> lines = buffer.left(end).split('\n');
        request.line = lines.value(0).trimmed();
        for (int i = 1; i < lines.size(); ++i) {
            const int colon = lines.at(i).indexOf(':');
            if (colon > 0) {
                request.headers.insert(lines.at(i).left(colon).trimmed().toLower(),
                                       lines.at(i).mid(colon + 1).trimmed());
            }
        }
        if (request.line.startsWith("CONNECT ")) {
            buffer.clear();
            requests.append(request);
            if (closeOnConnect) {
                socket->disconnectFromHost();
            }
            return;
        }
        const int length = request.header("content-length").toInt();
        if (buffer.size() < end + 4 + length) {
            return;
        }
        request.body = buffer.mid(end + 4, length);
        buffer.clear();
        requests.append(request);
        if (silent) {
            return;
        }
        QByteArray answer = "HTTP/1.1 " + QByteArray::number(status) + " Answer\r\nContent-Type: application/json\r\n"
                            + "Content-Length: " + QByteArray::number(announced >= 0 ? announced : body.size())
                            + "\r\nConnection: close\r\n" + extraHeaders + "\r\n" + body;
        socket->write(answer);
        if (!holdOpen) {
            socket->disconnectFromHost();
        }
    }

    QTcpServer server;
};
