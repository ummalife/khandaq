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

#include "src/video/videomode.h"

#include <QSize>
#include <QVector>

/**
 * KHANDAQ (calls audio and video, 30.11.2026): the size of the camera in a call. Before, a camera
 * the user chose no mode for (Settings > Video) opened at what the device gave, often 1080p or
 * more at 5 fps or at its own rate, and toxav took every pixel of it to its 600 kbit/s: a picture
 * of blocks, and the processor of both sides busy with it. The camera now opens at 640x480 at 30
 * fps when it has it, and no frame of a camera goes over 1280x720.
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
} // namespace CallVideoMode
