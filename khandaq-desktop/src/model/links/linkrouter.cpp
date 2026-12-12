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

#include "linkrouter.h"

#include <QDebug>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QJsonDocument>
#include <QJsonObject>
#include <QSaveFile>

#include <utility>

namespace Links {

namespace {
/** A slot file larger than this is not ours: it is dropped unread. */
constexpr qint64 maxSlotBytes = 16 * 1024;
const QString linkField = QStringLiteral("link");
const QString storedAtField = QStringLiteral("stored_at");
} // namespace

// ---- PendingLinkStore ----

PendingLinkStore::PendingLinkStore(QString path)
    : filePath{std::move(path)}
{
}

bool PendingLinkStore::put(const QString& text, qint64 storedAt)
{
    if (text.isEmpty() || text.size() > maxInputChars) {
        return false;
    }
    QJsonObject slot;
    slot.insert(linkField, text);
    // A double holds every second of the next 285 million years exactly.
    slot.insert(storedAtField, static_cast<double>(storedAt));
    QDir().mkpath(QFileInfo(filePath).absolutePath());
    QSaveFile file(filePath);
    if (!file.open(QIODevice::WriteOnly)) {
        qWarning() << "The pending link could not be kept:" << file.errorString();
        return false;
    }
    file.write(QJsonDocument(slot).toJson(QJsonDocument::Compact));
    if (!file.commit()) {
        qWarning() << "The pending link could not be kept:" << file.errorString();
        return false;
    }
    QFile::setPermissions(filePath, QFileDevice::ReadOwner | QFileDevice::WriteOwner);
    return true;
}

QString PendingLinkStore::take(qint64 now)
{
    QFile file(filePath);
    if (!file.exists()) {
        return QString();
    }
    QByteArray bytes;
    if (file.size() <= maxSlotBytes && file.open(QIODevice::ReadOnly)) {
        bytes = file.read(maxSlotBytes);
        file.close();
    }
    // Emptied before anything is shown: a link is delivered at most once.
    clear();
    const QJsonObject slot = QJsonDocument::fromJson(bytes).object();
    const QString text = slot.value(linkField).toString();
    const QJsonValue storedAt = slot.value(storedAtField);
    if (text.isEmpty() || text.size() > maxInputChars || !storedAt.isDouble()) {
        return QString();
    }
    if (!pendingIsFresh(static_cast<qint64>(storedAt.toDouble()), now)) {
        qDebug() << "A pending link was too old, or kept by a clock that went back: dropped";
        return QString();
    }
    return text;
}

bool PendingLinkStore::isEmpty() const
{
    return !QFile::exists(filePath);
}

QString PendingLinkStore::path() const
{
    return filePath;
}

void PendingLinkStore::clear()
{
    if (QFile::exists(filePath) && !QFile::remove(filePath)) {
        qWarning() << "The pending link could not be removed";
    }
}

// ---- Router ----

Router::Router(PendingLinkStore& store_, Readiness ready_, Clock clock_)
    : store{store_}
    , ready{std::move(ready_)}
    , clock{std::move(clock_)}
{
}

void Router::setHandler(const QString& kind, Handler handler)
{
    handlers.insert(kind, std::move(handler));
}

void Router::setErrorHandler(ErrorHandler handler)
{
    errorHandler = std::move(handler);
}

void Router::setKindReader(Claim claims, Taker take)
{
    kindClaims = std::move(claims);
    kindTaker = std::move(take);
}

Decision Router::open(const QString& text)
{
    const bool isReady = ready && ready();
    Decision decision = decide(text, isReady ? AppState::Ready : AppState::Locked);
    // A kind the parser does not know but a reader of the app does: its preview, never an error.
    if (decision.what == Decision::Do::ShowError && decision.code == QLatin1String("unsupported_kind")
        && kindClaims && kindTaker && kindClaims(text)) {
        qDebug() << "A link went to the reader of its kind";
        decision.what = Decision::Do::ShowCard;
        decision.message.clear();
        kindTaker(text);
        return decision;
    }
    // A link the window cannot show yet waits as one that came before sign-in does.
    if (decision.what == Decision::Do::ShowCard && !handlers.value(decision.link.kind)) {
        decision.what = Decision::Do::StorePending;
        decision.pending = decision.link.canonical;
    }
    switch (decision.what) {
    case Decision::Do::Ignore:
        if (!decision.code.isEmpty() && decision.code != QLatin1String("empty")) {
            qDebug() << "A link was not ours and was left alone:" << decision.code;
        }
        break;
    case Decision::Do::StorePending:
        qDebug() << "A link waits for the profile to open";
        store.put(decision.pending, clock());
        break;
    case Decision::Do::ShowError:
        qDebug() << "A link was refused:" << decision.code << decision.link.detail;
        if (errorHandler) {
            errorHandler(decision.message, decision.code);
        }
        break;
    case Decision::Do::ShowCard:
        handlers.value(decision.link.kind)(decision.link);
        break;
    }
    return decision;
}

bool Router::deliverPending()
{
    if (!ready || !ready() || store.isEmpty()) {
        return false;
    }
    const QString text = store.take(clock());
    if (text.isEmpty()) {
        return false;
    }
    open(text);
    return true;
}

bool Router::takeEvent(const QByteArray& data, void* router)
{
    static_cast<Router*>(router)->open(QString::fromUtf8(data));
    return true;
}

StartArgument startArgumentOf(const QString& argument)
{
    if (isOurs(argument)) {
        return StartArgument::Link;
    }
    // KHANDAQ (PRF-02): a backup goes to Import profile as a profile file does.
    if (argument.endsWith(QLatin1String(".tox"))
        || argument.endsWith(QLatin1String(".kbk"), Qt::CaseInsensitive)) {
        return StartArgument::ProfileFile;
    }
    return StartArgument::Other;
}

QByteArray eventDataOf(const QString& argument, int capacity)
{
    QByteArray data = argument.left(maxInputChars + 1).toUtf8();
    if (capacity <= 0) {
        return QByteArray();
    }
    if (data.size() >= capacity) {
        data.truncate(capacity - 1);
    }
    return data;
}

} // namespace Links
