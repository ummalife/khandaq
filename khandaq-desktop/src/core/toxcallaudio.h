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
#include <QObject>

#include <cstddef>
#include <cstdint>
#include <functional>
#include <memory>

class IAudioControl;
class IAudioSource;

/**
 * KHANDAQ (calls audio, 30.11.2026): how a call takes the frames of its microphone
 * (IAudioSource::frameAvailable). The audio thread gives each frame in the backend's one buffer,
 * which it fills again with the next frame 20 ms later and frees when the device changes; a call
 * sends on its own thread. Before, a call had the address of that buffer queued to it and sent
 * whatever the buffer held by then: the next frame, a frame half written, or memory freed. Now each
 * frame is copied on the audio thread while the signal holds it, and the copy goes to the call.
 */
namespace ToxCallAudio {
using Send = std::function<void(const int16_t*, size_t samples, uint8_t channels, uint32_t rate)>;

/**
 * Connects the frames of source to send, which gets a copy of each on the thread of receiver, in
 * one channel (KHANDAQ, calls audio, 30.11.2026: the mean of the channels of the capture). The
 * connection goes with receiver or source; posted copies go with receiver. receiver owns source,
 * or outlives it: the audio thread may emit until the source is destroyed. Without a source (no
 * microphone) nothing is connected.
 */
QMetaObject::Connection relay(IAudioSource* source, QObject& receiver, Send send);

/**
 * KHANDAQ (calls audio, 30.11.2026): the microphone of a call, whose frames go to send on the
 * thread the call lives on. A source goes with its device (IAudioSource::invalidated: another
 * microphone was chosen, or this one went): the call then takes a new one from audio and sends its
 * frames as it sent the first's. Before, a group call went on with the source that went, and its
 * microphone stayed silent to the end of the call. The call owns it, and is its parent: it goes
 * to the thread the call is moved to (CoreAV's), and send runs there.
 */
class Microphone : public QObject
{
public:
    Microphone(IAudioControl& audio, Send send, QObject* call);
    ~Microphone() override;

    /** The source the frames come from now; none when audio has no microphone. */
    IAudioSource* source() const;

private:
    void open();

    IAudioControl& audio;
    const Send send;
    std::unique_ptr<IAudioSource> current;
};
} // namespace ToxCallAudio
