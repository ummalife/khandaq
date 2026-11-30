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

#include <QMetaObject>

#include <cstddef>
#include <cstdint>
#include <functional>

class IAudioSource;
class QObject;

/**
 * KHANDAQ (calls audio, 30.11.2026): how a call takes the frames of its microphone
 * (IAudioSource::frameAvailable). The audio thread gives each frame in the backend's one buffer,
 * which it fills again with the next frame 20 ms later and frees when the device changes; a call
 * sends on its own thread. Before, a call had the address of that buffer queued to it and sent
 * whatever the buffer held by then: the next frame, a frame half written, or memory freed. Now each
 * frame is copied on the audio thread while the signal holds it, and the copy goes to the call.
 */
namespace ToxCallAudio {
using Send = std::function<void(const int16_t* pcm, size_t samples, uint8_t channels, uint32_t rate)>;

/**
 * Connects the frames of source to send, which gets a copy of each on the thread of receiver. The
 * connection goes with receiver or source; posted copies go with receiver. receiver owns source,
 * or outlives it: the audio thread may emit until the source is destroyed. Without a source (no
 * microphone) nothing is connected.
 */
QMetaObject::Connection relay(IAudioSource* source, QObject& receiver, Send send);
} // namespace ToxCallAudio
