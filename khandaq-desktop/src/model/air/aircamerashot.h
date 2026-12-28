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

#include "src/model/air/aircameraquality.h"
#include "src/model/air/aircircleencoder.h"

#include <QSize>
#include <QString>

/**
 * KHANDAQ (parity MED-07, docs/MESSAGE-MENU.md section 4.3): what Camera of the attach menu makes on
 * a computer. A photo is the camera's latest picture as it is, not mirrored, written as a JPEG
 * with nothing but its pixels. A video is the camera's pictures fitted into 1280 by 720 (or 720 by
 * 1280) in their own proportions, coded as a circle's are (AirCircleEncoder: x264, H.264 Main, 30
 * a second) at videoKbps, with the microphone's sound as AAC-LC, in an MP4 of the app's own
 * writer, for at most maxVideoMs, the length the phones' cameras record (iOS's
 * UIImagePickerController stops at 600 s). Ten minutes stay under the 200 MiB every receiver takes
 * (docs/LARGE-FILES.md).
 */
namespace Air {
namespace CameraShot {

constexpr qint64 maxVideoMs = 10 * 60 * 1000;
/** The box the pictures of a video fit in, its long and its short side. */
constexpr int boxLong = 1280;
constexpr int boxShort = 720;
constexpr int videoKbps = 2000;
constexpr int videoMaxKbps = 2400;
/** The quality a photo is written with (Qt's JPEG writer, 0 to 100). */
constexpr int photoQuality = 90;

/**
 * The size of the pictures of a video of a camera whose pictures are camera: its proportions, no
 * larger than the box turned as the camera is (a camera taller than wide, 720 by 1280), never
 * larger than the camera's, each side even. An empty size for a camera of no size.
 */
QSize videoSize(const QSize& camera);

/** What x264 codes a video of that camera as: videoSize, videoKbps under videoMaxKbps, level 3.1. */
AirCircleEncoder::Format videoFormat(const QSize& camera);

/** The time a video has run and the most it may, as the camera shows it: "0:05 / 10:00". */
QString timeText(qint64 elapsedMs);

/**
 * KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8.3): the longest video of quality, in ms.
 * Ten minutes, the length the phones' cameras record. Full HD takes twice the data: while this
 * build sends no group file over 200 MiB (groupV2Send, LargeFiles::groupV2Send), five minutes of
 * it, so that a video stays one every group takes; with that on, ten.
 */
constexpr qint64 videoLimitMs(Air::CameraQuality::Choice, bool)
{
    // Declared with the behaviour the app had: one length for every video.
    return maxVideoMs;
}

/**
 * The size of the pictures of a video in quality of a camera whose pictures are camera: as
 * videoSize, in the box of the quality in force (Air::CameraQuality::acting): 1280 by 720 in HD,
 * 1920 by 1080 in Full HD.
 */
QSize videoSize(const QSize& camera, Air::CameraQuality::Choice quality);

/**
 * What x264 codes a video in quality of that camera as: in HD 2000 kbit/s under 2400, level 3.1,
 * on one thread; in Full HD 4000 under 4800, level 4, on four threads.
 */
AirCircleEncoder::Format videoFormat(const QSize& camera, Air::CameraQuality::Choice quality);

/** The time a video has run and the most it may, limitMs: "0:05 / 5:00". */
QString timeText(qint64 elapsedMs, qint64 limitMs);

} // namespace CameraShot
} // namespace Air
