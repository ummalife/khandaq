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

#include "src/model/links/links.h"

#include <QByteArray>
#include <QHash>
#include <QString>

#include <functional>

namespace Links {

/**
 * KHANDAQ (links, task 11): the one slot of a link that came before the profile was open
 * (LINKS.md §8): {link, stored_at} in a small file next to the global settings, so that a link
 * clicked at the start window survives a restart until sign-in. A new link replaces the old one;
 * taking it empties the slot whatever its age. The file holds an address that is public by design
 * and lives at most 7 days.
 */
class PendingLinkStore
{
public:
    explicit PendingLinkStore(QString path);

    /** Keeps text as the pending link, stored at storedAt (seconds since the epoch). */
    bool put(const QString& text, qint64 storedAt);
    /**
     * The pending link if it is still fresh at now, else a null string. The slot is emptied before
     * this returns, so a link is delivered at most once.
     */
    QString take(qint64 now);
    bool isEmpty() const;
    QString path() const;

private:
    void clear();

    QString filePath;
};

/**
 * KHANDAQ (links, task 11): the one router of the desktop. Every entry point (a start argument,
 * another instance over IPC, macOS, the paste button of first launch) hands it the raw text; it
 * keeps a link while the app is not ready and gives one to the handler of its kind once it is. A
 * handler shows a card; nothing here sends, joins, accepts or unblocks anything.
 */
class Router
{
public:
    using Handler = std::function<void(const Link& link)>;
    /** message is "damaged", "update" or "not_khandaq"; code is the refusal code, for logs. */
    using ErrorHandler = std::function<void(const QString& message, const QString& code)>;
    /** Whether the main window is up with nothing in front of it. */
    using Readiness = std::function<bool()>;
    /** Seconds since the epoch. */
    using Clock = std::function<qint64()>;

    Router(PendingLinkStore& store, Readiness ready, Clock clock);

    /** The handler of a kind ("u", "g"); a new kind is one more handler and its vectors. */
    void setHandler(const QString& kind, Handler handler);
    void setErrorHandler(ErrorHandler handler);
    /**
     * KHANDAQ (task 16, stage 5): a kind this parser stops at as unsupported_kind and another part of the app reads
     * on: kind "a", the import preview of Appearance (docs/LINKS.md §2.1, §7). claims says whether a text is a link
     * of that kind; take gets it, as it came, once the app is ready. One that comes earlier waits as every pending
     * link does. Nothing is applied by a link: take shows a preview.
     */
    using Claim = std::function<bool(const QString& text)>;
    using Taker = std::function<void(const QString& text)>;
    void setKindReader(Claim claims, Taker take);

    /** A link from any entry point: shown, kept or ignored (Links::decide). */
    Decision open(const QString& text);
    /** The pending link, once, if the app is ready; true when one was delivered. */
    bool deliverPending();
    /**
     * The handler of the IPC event that hands a link over (IPC::registerEventHandler, router as
     * userData): the text goes to open(). True whatever it holds, so the instance that posted it
     * is done with it and does not start one more.
     */
    static bool takeEvent(const QByteArray& data, void* router);

private:
    PendingLinkStore& store;
    Readiness ready;
    Clock clock;
    QHash<QString, Handler> handlers;
    ErrorHandler errorHandler;
    Claim kindClaims;
    Taker kindTaker;
};

/** KHANDAQ (links, task 11): what the first start argument of the app is (AppManager::run). */
enum class StartArgument
{
    /** Anything parse_link calls ours, refused ones included: the router says why. */
    Link,
    /** A profile file, moved in from the start window. */
    ProfileFile,
    /** Not the app's: left alone, as if there were no argument. */
    Other,
};
StartArgument startArgumentOf(const QString& argument);

/**
 * The data of the IPC event that hands a start argument to the instance that runs, in fewer than
 * capacity bytes. A text too long for it is cut after maxInputChars + 1 characters, and then
 * bytes: it still reads as too long, or as holding characters a link has not, as the whole one.
 */
QByteArray eventDataOf(const QString& argument, int capacity);

} // namespace Links
