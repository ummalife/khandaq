/*
    Copyright © 2021 by The qTox Project Contributors

    This file is part of qTox, a Qt-based graphical interface for Tox.

    qTox is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    qTox is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with qTox.  If not, see <http://www.gnu.org/licenses/>.
*/

#include "audio/iaudiosink.h"

#include <QFile>

namespace {
/** The name of a sound in its files (docs/SOUNDS.md, "The sounds"). */
QString soundName(IAudioSink::Sound s)
{
    switch (s) {
    case IAudioSink::Sound::Test:
    case IAudioSink::Sound::NewMessage:
        return QStringLiteral("notification");
    case IAudioSink::Sound::IncomingCall:
        return QStringLiteral("call_incoming");
    case IAudioSink::Sound::OutgoingCall:
        return QStringLiteral("call_outgoing");
    case IAudioSink::Sound::CallEnd:
        return QStringLiteral("call_ended");
    case IAudioSink::Sound::MessageIn:
        return QStringLiteral("message_in");
    case IAudioSink::Sound::MessageOut:
        return QStringLiteral("message_out");
    case IAudioSink::Sound::CallWaiting:
        return QStringLiteral("call_waiting");
    case IAudioSink::Sound::CallConnected:
        return QStringLiteral("call_connected");
    }
    assert(false);
    return {};
}

/** A chat sound: the set picks its file. The call sounds are the same in every set. */
bool comesInSets(IAudioSink::Sound s)
{
    return s == IAudioSink::Sound::Test || s == IAudioSink::Sound::NewMessage
           || s == IAudioSink::Sound::MessageIn || s == IAudioSink::Sound::MessageOut;
}

/** A set id is lowercase letters (docs/SOUNDS.md, "Sound sets"); nothing else names a file. */
bool isSetId(const QString& set)
{
    if (set.isEmpty()) {
        return false;
    }
    for (const QChar c : set) {
        if (c < QLatin1Char('a') || c > QLatin1Char('z')) {
            return false;
        }
    }
    return true;
}
} // namespace

IAudioSink::~IAudioSink() = default;

QString IAudioSink::getSound(Sound s, const QString& set)
{
    const QString name = soundName(s);
    // Drops keeps the names version 1 shipped; a set this version does not have (one a newer
    // version added) plays as Drops (rule 9).
    if (comesInSets(s) && set != QLatin1String("drops") && isSetId(set)) {
        const QString path = QStringLiteral(":/audio/khandaq_%1_%2.s16le.pcm").arg(set, name);
        if (QFile::exists(path)) {
            return path;
        }
    }
    return QStringLiteral(":/audio/khandaq_%1.s16le.pcm").arg(name);
}
