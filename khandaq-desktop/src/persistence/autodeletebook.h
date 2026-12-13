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

#include "src/model/air/airautodeletepeople.h"

#include <memory>

class RawDatabase;

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md): the timers and the ends of auto-delete, in the tables of
 * schema 20 of the history (DbUpgrader::autoDeleteSchema), beside the messages, whose own tables
 * do not change. The engine (Air::AutoDelete::People) reads them once at the start and writes each
 * change through.
 */
class AutoDeleteBook : public Air::AutoDelete::Store
{
public:
    explicit AutoDeleteBook(std::shared_ptr<RawDatabase> db);

    QHash<QString, Air::AutoDelete::Held> timers() override;
    void saveTimer(const QString& chat, const Air::AutoDelete::Held& held) override;
    QVector<Air::AutoDelete::End> ends() override;
    void putEnd(const Air::AutoDelete::End& end) override;
    void dropEnd(const QString& entry) override;

    /** The kept changes as the table keeps them: "version:period:at", separated by spaces. */
    static QString changesText(const QVector<Air::AutoDelete::Change>& changes);
    static QVector<Air::AutoDelete::Change> changesOf(const QString& text);

private:
    std::shared_ptr<RawDatabase> db;
};
