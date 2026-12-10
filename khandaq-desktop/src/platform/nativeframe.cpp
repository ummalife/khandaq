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

#include "nativeframe.h"

// askTitle walks a braced list, which needs this header: the libstdc++ of the Linux builder (GCC 13)
// does not bring it in through <functional>.
#include <initializer_list>

namespace {
// DWMWA_USE_IMMERSIVE_DARK_MODE: 20 since Windows 10 version 2004 (build 19041), 19 on the builds
// 17763 to 18363; MinGW's headers have neither.
constexpr int darkTitleAttribute = 20;
constexpr int darkTitleAttributeBefore2004 = 19;
} // namespace

int NativeFrame::askTitle(const TitleRequest& request, bool dark)
{
    for (const int attribute : {darkTitleAttribute, darkTitleAttributeBefore2004}) {
        if (request(attribute, dark)) {
            return attribute;
        }
    }
    return 0;
}
