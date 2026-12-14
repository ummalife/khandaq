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

#include "src/model/air/airforwardtargets.h"

#include <QString>
#include <QVector>

#include <functional>

class AirChatPicker;
class AirDialog;
class QWidget;

/**
 * KHANDAQ (parity SYS-01, docs/DESIGN-forward-multi.md section 7): the question of files another
 * program shared: "Send to" over the window, with the picker of a forward (AirChatPicker), one chat
 * at a time and no comment. A chat that takes no file now is dimmed with its reason. Next, on once
 * a chat is chosen, Enter and a double click give the chat chosen; Cancel and Esc give nothing.
 * Then the chat opens with the files in its usual dialog, where Send sends them
 * (Widget::shareFiles).
 */
namespace AirShareDialog {

/** The object name of the picker in the dialog. */
extern const char pickerName[];

/** The question over anchor's window; null when anchor has none. */
AirDialog* ask(QWidget* anchor, const QVector<Air::ForwardChat>& chats,
               std::function<void(const QString& entryId)> chosen);

/** The picker of a question ask made; null for another dialog. */
AirChatPicker* pickerOf(AirDialog* dialog);

} // namespace AirShareDialog
