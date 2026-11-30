/*
    Copyright © 2017-2019 by The qTox Project Contributors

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

#include "toxstring.h"

#include <QByteArray>
#include <QString>

#include <cassert>
#include <climits>

/**
 * @class ToxString
 * @brief Helper to convert safely between strings in the c-toxcore representation and QString.
 */

/**
 * @brief Creates a ToxString from a QString.
 * @param string Input text.
 */
ToxString::ToxString(const QString& text)
    : ToxString(text.toUtf8())
{
}

/**
 * @brief Creates a ToxString from bytes in a QByteArray.
 * @param text Input text.
 */
ToxString::ToxString(const QByteArray& text)
    : string(text)
{
}

/**
 * @brief Creates a ToxString from the representation used by c-toxcore.
 * @param text Pointer to the beginning of the text.
 * @param length Number of bytes to read from the beginning.
 */
ToxString::ToxString(const uint8_t* text, size_t length)
{
    assert(length <= INT_MAX);
    string = QByteArray(reinterpret_cast<const char*>(text), length);
}

/**
 * @brief Returns a pointer to the beginning of the string data.
 * @return Pointer to the beginning of the string data.
 */
const uint8_t* ToxString::data() const
{
    return reinterpret_cast<const uint8_t*>(string.constData());
}

/**
 * @brief Get the number of bytes in the string.
 * @return Number of bytes in the string.
 */
size_t ToxString::size() const
{
    return string.size();
}

/**
 * @brief Gets the string as QString: every byte, a zero byte too, invalid UTF-8 as U+FFFD.
 * @return QString representation of the string.
 *
 * KHANDAQ (names, 30.11.2026): QString::fromUtf8(QByteArray) stops at the first zero byte, so a
 * name "Alice\0<b>..." was "Alice" here and the whole string on the phones (NAMES.md §5.1).
 * Names, group names, topics and file names are decoded whole and cleaned where they are shown.
 */
QString ToxString::getQString() const
{
    return QString::fromUtf8(string.constData(), string.size());
}

/**
 * @brief Gets the text of a message: up to the first zero byte, as clients have always read one.
 * @return QString representation of the text before any zero byte.
 *
 * A message may carry bytes of its own after a zero byte (MsgV3::textOf takes off the one trailer
 * it knows); what comes after the first zero byte is not words to show.
 */
QString ToxString::getMessageText() const
{
    const uint length = qstrnlen(string.constData(), static_cast<uint>(string.size()));
    return QString::fromUtf8(string.constData(), static_cast<int>(length));
}

/**
 * @brief getBytes Gets the bytes of the string.
 * @return Bytes of the string as QByteArray.
 */
QByteArray ToxString::getBytes() const
{
    return QByteArray(string);
}
