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

#include "airsharedialog.h"

#include "src/widget/air/airchatpicker.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstrings.h"

#include <QPointer>

namespace AirShareDialog {

const char pickerName[] = "sharePicker";

AirDialog* ask(QWidget* anchor, const QVector<Air::ForwardChat>& chats,
               std::function<void(const QString& entryId)> chosen)
{
    auto* const picker = new AirChatPicker();
    picker->setObjectName(QLatin1String(pickerName));
    // One chat, as a dropped file goes to one; the words go with the files, in that chat's dialog.
    picker->setOneChat(true);
    picker->setCommentShown(false);
    picker->setChats(chats);
    const QPointer<AirChatPicker> shown(picker);
    AirDialog* const dialog = AirDialog::confirm(
        anchor, AirStrings::text(AirStrings::Text::ShareTitle), QString(),
        AirStrings::text(AirStrings::Text::ShareNext), AirDialog::Verb::Ink,
        [shown, chosen] {
            // Read once into a plain pointer: GCC's -Wnull-dereference in the strict build.
            AirChatPicker* const now = shown.data();
            if (now && !now->chosenIds().isEmpty() && chosen) {
                chosen(now->chosenIds().constFirst());
            }
        });
    if (!dialog) {
        delete picker;
        return nullptr;
    }
    dialog->setObjectName(QStringLiteral("shareDialog"));
    dialog->setContent(picker);
    const QPointer<AirDialog> asking(dialog);
    const auto follow = [asking, shown] {
        AirDialog* const question = asking.data();
        AirChatPicker* const now = shown.data();
        if (question && now) {
            question->setVerbEnabled(!now->chosenIds().isEmpty());
        }
    };
    QObject::connect(picker, &AirChatPicker::choiceChanged, dialog, follow);
    QObject::connect(picker, &AirChatPicker::heightChanged, dialog, &AirDialog::contentChanged);
    QObject::connect(picker, &AirChatPicker::sendAsked, dialog, [asking] {
        if (AirDialog* const question = asking.data()) {
            question->accept();
        }
    });
    follow();
    picker->focusSearch();
    return dialog;
}

AirChatPicker* pickerOf(AirDialog* dialog)
{
    return dialog ? dialog->findChild<AirChatPicker*>(QLatin1String(pickerName)) : nullptr;
}

} // namespace AirShareDialog
