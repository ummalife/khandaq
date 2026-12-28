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
#include "src/video/videomode.h"

#include <QSize>
#include <QVector>

/**
 * KHANDAQ (calls audio and video, 30.11.2026): the size of the camera in a call. Before, a camera
 * the user chose no mode for (Settings > Video) opened at what the device gave, often 1080p or
 * more at 5 fps or at its own rate, and toxav took every pixel of it to its 600 kbit/s: a picture
 * of blocks, and the processor of both sides busy with it.
 * KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): the camera opens at the size of Camera
 * quality, as on the phones; what a call sends of it is the ladder's (CallVideoLadder).
 */
namespace CallVideoMode {
constexpr int maxWidth = 1280;
constexpr int maxHeight = 720;

/**
 * The mode a call opens a camera at when the user chose none: 640x480 at 30 fps, else 1280x720 at
 * 30 fps, else the largest within 1280x720 at 24 fps or more (the nearest 30), else the smallest
 * there is. None of more than 60 fps. A mode of 0x0 when none is left (no modes listed).
 */
VideoMode preferred(const QVector<VideoMode>& modes);
/** The index of preferred(modes) in modes, -1 when there is none. */
int preferredIndex(const QVector<VideoMode>& modes);

/**
 * The size a frame of a camera of size goes at: as it is within 1280x720, else the largest of its
 * shape within it, with even sides (as toxav's H.264 needs).
 */
QSize capped(const QSize& size);

/**
 * The mode a camera opens at in quality: in Full HD 1920x1080, else 1280x720, else 640x480; in HD
 * 1280x720, else 640x480; each at 24 to 60 fps, the rate nearest 30. Else the largest within the
 * box of the quality at 24 to 60 fps (the rate nearest 30), else the smallest there is of 60 fps
 * or less. A mode of 0x0 when none is left (no modes listed).
 */
VideoMode preferred(const QVector<VideoMode>& modes, Air::CameraQuality::Choice quality);
/** The index of preferred(modes, quality) in modes, -1 when there is none. */
int preferredIndex(const QVector<VideoMode>& modes, Air::CameraQuality::Choice quality);
/** Whether a camera of modes opens in Full HD at 1080 lines or more; else Full HD stands off. */
bool givesFullHd(const QVector<VideoMode>& modes);
/** The box of quality: 1280x720 in HD, 1920x1080 in Full HD. */
QSize box(Air::CameraQuality::Choice quality);
} // namespace CallVideoMode
