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

#include "airwordsafterfile.h"

#include <QFileInfo>

namespace Air {

void WordsAfterFile::newSend()
{
    offeredPaths.clear();
}

void WordsAfterFile::offered(const QString& path)
{
    offeredPaths.insert(path);
}

bool WordsAfterFile::hold(const QString& path, bool isAction, const QString& text)
{
    Words words;
    words.isAction = isAction;
    words.text = text;
    return hold(path, words);
}

bool WordsAfterFile::hold(const QString& path, const Words& words)
{
    if (path.isEmpty() || !offeredPaths.contains(path)) {
        return false;
    }
    Held made;
    made.path = path;
    made.words = words;
    held.append(made);
    return true;
}

QVector<WordsAfterFile::Words> WordsAfterFile::started(const QString& path)
{
    offeredPaths.remove(path);
    QVector<Words> going;
    for (int i = 0; i < held.size();) {
        if (held.at(i).path == path) {
            going.append(held.takeAt(i).words);
        } else {
            ++i;
        }
    }
    return going;
}

QVector<WordsAfterFile::Words> WordsAfterFile::failed(const QString& fileName)
{
    for (const Held& one : held) {
        if (QFileInfo(one.path).fileName() == fileName) {
            return started(one.path);
        }
    }
    return {};
}

QVector<WordsAfterFile::Words> WordsAfterFile::all()
{
    QVector<Words> going;
    for (const Held& one : held) {
        going.append(one.words);
    }
    held.clear();
    offeredPaths.clear();
    return going;
}

bool WordsAfterFile::waiting() const
{
    return !held.isEmpty();
}

} // namespace Air
