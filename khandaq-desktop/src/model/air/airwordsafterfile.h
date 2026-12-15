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
#include <QSet>
#include <QString>
#include <QVector>

namespace Air {

/**
 * KHANDAQ (MED-07, design/DESIGN.md "A caption"): the words of a Send that took a file to a person, its caption.
 * A phone and the desktop take the text of its author that comes 0 to 5 s after a photo or a video for its caption
 * (Air::isCaption), so the words go once the file's offer went, after its entry here and on the person's device:
 * they wait while the file is on its way to the node (offered, then hold), and go when its offer went (started),
 * when it failed (failed, by the file's name, as the core says it) or when they waited long enough (all). Words of a
 * file this Send did not offer go at once (hold says no).
 */
class WordsAfterFile
{
public:
    struct Words
    {
        bool isAction = false;
        QString text;
        /**
         * KHANDAQ (15.12.2026, inbox #171): the line of a forwarded file goes as words do, after the
         * entry of its file: wireId, the tag of the line, is its msgV3 id, and fileId the id of its
         * file (Air::FileLine); both empty for words of a Send.
         */
        QByteArray wireId;
        QByteArray fileId;
    };

    /** A Send begins: only its files may hold its words back. */
    void newSend();
    /** The file at path went to the node in this Send. */
    void offered(const QString& path);
    /** The words wait for the file at path; false, and they go at once, when it was not offered. */
    bool hold(const QString& path, bool isAction, const QString& text);
    /** As above, for words that carry ids of their own (the line of a forwarded file). */
    bool hold(const QString& path, const Words& words);
    /** The offer of the file at path went: the words that waited for it, in their order. */
    QVector<Words> started(const QString& path);
    /** The offer of a file of that name failed: the words of the first one so named, in their order. */
    QVector<Words> failed(const QString& fileName);
    /** Every word that waits, in their order: they waited long enough. */
    QVector<Words> all();
    bool waiting() const;

private:
    struct Held
    {
        QString path;
        Words words;
    };
    QVector<Held> held;
    QSet<QString> offeredPaths;
};

} // namespace Air
