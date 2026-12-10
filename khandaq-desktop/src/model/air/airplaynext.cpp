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

#include "airplaynext.h"

#include "src/model/air/airresume.h"

#include <algorithm>

namespace Air {
namespace PlayNext {

bool goesOn(How how, qint64 seekLeftMs, bool stayedOpen)
{
    if (how != How::End) {
        return false;
    }
    if (seekLeftMs >= 0 && seekLeftMs < handSeekTailMs) {
        return false;
    }
    return stayedOpen;
}

Step stepAt(const Row& row)
{
    if (row.hidden || row.deleted || (row.kind != Kind::Voice && row.kind != Kind::Circle)) {
        return Step::Pass;
    }
    switch (row.bytes) {
    case Bytes::Here:
        return Step::Play;
    case Bytes::Coming:
        return Step::Wait;
    case Bytes::Tap:
    case Bytes::Stopped:
        break;
    }
    return Step::End;
}

Next nextAfter(const std::vector<Row>& log, int ended)
{
    Next next;
    if (ended < 0 || ended >= static_cast<int>(log.size())) {
        return next;
    }
    for (int index = ended + 1; index < static_cast<int>(log.size()); ++index) {
        const Step step = stepAt(log[static_cast<size_t>(index)]);
        if (step != Step::Pass) {
            next.step = step;
            next.index = index;
            return next;
        }
    }
    return next;
}

Waited afterWait(qint64 wholeAtMs, qint64 stoppedAtMs, qint64 eventAtMs)
{
    Waited waited;
    // The last moment of the wait still plays; at the same moment as a cut, the cut wins.
    waited.plays = wholeAtMs >= 0 && wholeAtMs <= waitMs;
    waited.atMs = waitMs;
    for (const qint64 cut : {stoppedAtMs, eventAtMs}) {
        if (cut >= 0) {
            waited.plays = waited.plays && wholeAtMs < cut;
            waited.atMs = std::min(waited.atMs, cut);
        }
    }
    if (waited.plays) {
        waited.atMs = wholeAtMs;
    }
    return waited;
}

bool isSeen(const Span& row, const Span& view)
{
    return Resume::isSeen(row.top, row.bottom, view.top, view.bottom);
}

bool isWholeInView(const Span& row, const Span& view)
{
    if (row.bottom - row.top >= view.bottom - view.top) {
        return row.top <= view.top && row.bottom >= view.bottom;
    }
    return row.top >= view.top && row.bottom <= view.bottom;
}

Follow follow(const Span& view, bool endedSeen, const Span& next, bool circle, bool byHand,
              bool reduceMotion)
{
    Follow result;
    const double height = view.bottom - view.top;
    double top = view.top;
    if (endedSeen && !byHand && !isWholeInView(next, view)) {
        const double wanted = (next.bottom - next.top >= height || next.top < view.top)
                                  ? next.top
                                  : next.bottom - height;
        if (wanted != top) {
            result.move = true;
            top = wanted;
        }
    }
    result.top = result.move ? top : 0;
    result.animate = result.move && !reduceMotion;
    result.plays = !circle || isSeen(next, Span{top, top + height});
    return result;
}

int speedOf(Kind kind, int voiceSpeed)
{
    return kind == Kind::Circle ? circleSpeed : PlaybackSpeed::valid(voiceSpeed);
}

} // namespace PlayNext
} // namespace Air
