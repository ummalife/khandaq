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

#include "airtypescale.h"

#include "src/widget/air/airtokens.h"

#include <QtGlobal>
#include <algorithm>
#include <cmath>

namespace Air {
namespace TypeScale {

namespace {

namespace T = AirTokens::TypeScale;

double rounded(double value)
{
    return std::round(value * 10000.0) / 10000.0;
}

} // namespace

double preset(int index)
{
    return T::presets[qBound(0, index, presetCount - 1)];
}

double size(double value, Kind kind)
{
    const bool message = kind == Kind::Message;
    const double low = message                          ? T::messageMin
                       : kind == Kind::DesktopInterface ? T::interfaceDesktopMin
                                                        : T::interfaceMin;
    const double high = message                          ? T::messageMax
                        : kind == Kind::DesktopInterface ? T::interfaceDesktopMax
                                                         : T::interfaceMax;
    const double step = message ? T::messageStep : T::interfaceStep;
    const double kept = qBound(low, value, high);
    double best = low;
    double bestGap = -1;
    bool bestPreset = false;
    const auto consider = [&](double candidate, bool isPreset) {
        // To nine places, so that a tie in decimals is a tie in binary too.
        const double gap = std::round(std::fabs(candidate - kept) * 1e9) / 1e9;
        const bool better = bestGap < 0 || gap < bestGap
                            || (gap == bestGap && isPreset && !bestPreset)
                            || (gap == bestGap && isPreset == bestPreset && candidate > best);
        if (better) {
            best = candidate;
            bestGap = gap;
            bestPreset = isPreset;
        }
    };
    const int steps = static_cast<int>(std::lround((high - low) / step));
    for (int i = 0; i <= steps; ++i) {
        consider(rounded(low + i * step), false);
    }
    for (double candidate : T::presets) {
        if (candidate >= low && candidate <= high) {
            consider(candidate, true);
        }
    }
    return best;
}

int presetOf(double factor)
{
    for (int i = 0; i < presetCount; ++i) {
        if (std::fabs(T::presets[i] - factor) < 1e-6) {
            return i;
        }
    }
    return -1;
}

double messagePx(double basePx, double factor, double systemScale)
{
    // The clamp, unless the system's scale alone draws the role larger (derive.TypeScale.message_px, 05.12.2026).
    const double ceiling = std::max(T::messageMaxPx, basePx * systemScale);
    return rounded(std::min(basePx * factor * systemScale, ceiling));
}

bool accessibilityLayout(double factor, double systemScale)
{
    return factor * systemScale >= T::accessibilityLayoutFrom - 1e-9;
}

double rolePx(double defaultPx, double factor, double systemScale)
{
    // Twice the default, unless the system's scale alone draws the role larger (derive.TypeScale.role_px).
    const double ceiling = std::max(defaultPx * T::interfaceMaxFactor, defaultPx * systemScale);
    return rounded(std::min(defaultPx * factor * systemScale, ceiling));
}

double linePx(double defaultLine, double defaultPx, double px, Spacing spacing)
{
    const double ratio = spacing == Spacing::Compact   ? T::lineCompact
                         : spacing == Spacing::Relaxed ? T::lineRelaxed
                                                       : T::lineNormal;
    return rounded(defaultLine * (px / defaultPx) * (ratio / T::lineNormal));
}

double lineMultiple(Spacing spacing)
{
    const double ratio = spacing == Spacing::Compact   ? T::lineCompact
                         : spacing == Spacing::Relaxed ? T::lineRelaxed
                                                       : T::lineNormal;
    return ratio / T::lineNormal;
}

int heavier(int weight)
{
    for (const T::Heavier& pair : T::heavier) {
        if (pair.from == weight) {
            return pair.to;
        }
    }
    return weight;
}

double fromPixelSize(double px, double basePx)
{
    return size(px / basePx, Kind::Message);
}

} // namespace TypeScale
} // namespace Air
