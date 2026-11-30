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

#include "src/core/toxcallaudio.h"
#include "audio/iaudiocontrol.h"
#include "audio/iaudiosource.h"

#include <QDebug>

#include <utility>
#include <vector>

QMetaObject::Connection ToxCallAudio::relay(IAudioSource* source, QObject& receiver, Send send)
{
    if (!source) {
        return {};
    }
    QObject* const target = &receiver;
    // Direct: the frame is copied on the audio thread, while the signal holds its buffer. The copy
    // is posted to the receiver, whose posted calls go with it.
    return QObject::connect(
        source, &IAudioSource::frameAvailable, target,
        [target, send](const int16_t* pcm, size_t samples, uint8_t channels, uint32_t rate) {
            if (!pcm || samples == 0 || channels == 0) {
                return;
            }
            auto frame = std::make_shared<std::vector<int16_t>>(pcm, pcm + samples * channels);
            QMetaObject::invokeMethod(
                target,
                [send, frame, samples, channels, rate]() {
                    send(frame->data(), samples, channels, rate);
                },
                Qt::QueuedConnection);
        },
        Qt::DirectConnection);
}

ToxCallAudio::Microphone::Microphone(IAudioControl& audio_, Send send_, QObject* call)
    : QObject(call)
    , audio(audio_)
    , send(std::move(send_))
{
    open();
}

ToxCallAudio::Microphone::~Microphone() = default;

IAudioSource* ToxCallAudio::Microphone::source() const
{
    return current.get();
}

void ToxCallAudio::Microphone::open()
{
    current.reset();
    current = audio.makeSource();
    if (!current) {
        qWarning() << "A call has no microphone";
        return;
    }
    relay(current.get(), *this, send);
    // Queued: the source that went is let go on the call's thread, never while it emits.
    const auto reopen = [this]() { open(); };
    connect(current.get(), &IAudioSource::invalidated, this, reopen, Qt::QueuedConnection);
}
