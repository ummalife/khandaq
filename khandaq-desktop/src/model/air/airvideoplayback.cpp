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

#include "airvideoplayback.h"

#include "airvoiceseek.h"

#include <cmath>
#include <limits>

namespace Air {
namespace VideoPlayback {

bool atEnd(qint64 positionMs, qint64 lengthMs)
{
    return lengthMs > 0 && positionMs > 0 && lengthMs - positionMs <= atEndMs;
}

qint64 startAt(qint64 savedMs, qint64 lengthMs)
{
    if (savedMs <= 0 || atEnd(savedMs, lengthMs)) {
        return 0;
    }
    return lengthMs > 0 ? qMin(savedMs, lengthMs) : savedMs;
}

bool resumes(bool playingWhenTaken, bool playingNow)
{
    return playingWhenTaken && !playingNow;
}

int volumeStepped(int percent, int steps)
{
    const int from = qBound(0, percent, fullVolume);
    return qBound(0, from + steps * volumeStep, fullVolume);
}

double gainOf(int percent, bool muted)
{
    if (muted) {
        return 0.0;
    }
    const double share = static_cast<double>(qBound(0, percent, fullVolume)) / fullVolume;
    return share * share;
}

void applyGain(int16_t* samples, size_t count, double gain)
{
    if (!samples || !(gain < 1.0)) {
        return;
    }
    const double factor = gain > 0.0 ? gain : 0.0;
    for (size_t i = 0; i < count; ++i) {
        const long scaled = std::lround(static_cast<double>(samples[i]) * factor);
        samples[i] = static_cast<int16_t>(qBound<long>(std::numeric_limits<int16_t>::min(), scaled,
                                                       std::numeric_limits<int16_t>::max()));
    }
}

Key keyOf(int key, Qt::KeyboardModifiers modifiers, bool rightToLeft)
{
    // The keypad's arrows say so in the modifiers; anything else held leaves the key alone.
    if ((modifiers & ~Qt::KeypadModifier) != Qt::NoModifier) {
        return Key::None;
    }
    switch (key) {
    case Qt::Key_Escape:
        return Key::Close;
    case Qt::Key_Space:
    case Qt::Key_MediaPlay:
    case Qt::Key_MediaPause:
    case Qt::Key_MediaTogglePlayPause:
        return Key::PlayPause;
    case Qt::Key_Left:
    case Qt::Key_Right:
        return VoiceSeek::arrowSteps(key, rightToLeft) > 0 ? Key::Later : Key::Earlier;
    case Qt::Key_Up:
        return Key::Louder;
    case Qt::Key_Down:
        return Key::Quieter;
    case Qt::Key_M:
        return Key::Mute;
    case Qt::Key_PageUp:
        return Key::PreviousItem;
    case Qt::Key_PageDown:
        return Key::NextItem;
    default:
        return Key::None;
    }
}

} // namespace VideoPlayback
} // namespace Air
