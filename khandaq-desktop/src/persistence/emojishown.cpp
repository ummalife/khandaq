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

#include "emojishown.h"
#include "emojirules.h"

#include <atomic>

namespace {
std::atomic<bool> hiding{false};
} // namespace

namespace EmojiShown {

bool hidesLivingBeings()
{
    return hiding.load();
}

void setHidesLivingBeings(bool hide)
{
    hiding.store(hide);
}

QString drawn(const QString& text)
{
    return EmojiRules::drawn(text, hidesLivingBeings());
}

bool showsHiddenNote(const QString& text)
{
    return EmojiRules::hiddenNote(text, hidesLivingBeings());
}

bool offered(const QString& emoji)
{
    return EmojiRules::offered(emoji, hidesLivingBeings());
}

} // namespace EmojiShown
