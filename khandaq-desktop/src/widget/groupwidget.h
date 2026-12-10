/*
    Copyright © 2014-2019 by The qTox Project Contributors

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

#pragma once

#include "genericchatroomwidget.h"

#include "src/model/chatroom/groupchatroom.h"
#include "src/model/friendlist/ifriendlistitem.h"
#include "src/core/groupid.h"
#include "src/core/toxpk.h"

#include <functional>
#include <memory>

class Settings;
class Style;

class GroupWidget final : public GenericChatroomWidget, public IFriendListItem
{
    Q_OBJECT
public:
    GroupWidget(std::shared_ptr<GroupChatroom> chatroom_, bool compact, Settings& settings,
        Style& style);
    ~GroupWidget();
    void setAsInactiveChatroom() final;
    void setAsActiveChatroom() final;
    void updateStatusLight() final;
    void resetEventFlags() final;
    QString getStatusString() const final;
    Group* getGroup() const final;
    const Chat* getChat() const final;
    void setName(const QString& name);
    /** Edits the title in place, or in a dialog while the old list row is hidden. */
    void editName();
    /**
     * The group's menu at globalPos. leadingActions, owned by the caller, stand first: the Air list
     * puts its favourite toggle there. Without offersGroupId the menu does not copy the group's
     * id: a group by invitation only does not share its key. KHANDAQ (parity CNT-07):
     * afterWallpaper, owned by the caller too, stand right after Wallpaper: the Air list puts
     * Select there (MESSAGE-MENU.md 5.1).
     */
    void showContextMenu(const QPoint& globalPos, const QList<QAction*>& leadingActions = {},
                         bool offersGroupId = true, const QList<QAction*>& afterWallpaper = {});
    /**
     * KHANDAQ (inbox #13, 27.11): asked as the menu opens whether it offers Rename: while our role
     * may change the name (GroupChatForm::offersRename). Without it, the menu offers Rename.
     */
    void setRenameOffered(std::function<bool()> offered);

    bool isFriend() const final;
    bool isGroup() const final;
    QString getNameItem() const final;
    bool isOnline() const final;
    bool widgetIsVisible() const final;
    QDateTime getLastActivity() const final;
    QWidget* getWidget() final;
    void setWidgetVisible(bool visible) final;

signals:
    void groupWidgetClicked(GroupWidget* widget);
    void removeGroup(const GroupId& groupId);
    /** A contact dropped on the row: Widget invites them now, or once they are online. */
    void inviteRequested(const ToxPk& friendPk);
    /**
     * KHANDAQ (task 16, stage 3, part 2): Wallpaper from the menu of the list: the group opens with
     * its Wallpaper page over it.
     */
    void wallpaperRequested(GroupWidget* widget);

protected:
    void contextMenuEvent(QContextMenuEvent* event) final;
    void mousePressEvent(QMouseEvent* event) final;
    void mouseMoveEvent(QMouseEvent* event) final;
    void dragEnterEvent(QDragEnterEvent* ev) override;
    void dragLeaveEvent(QDragLeaveEvent* ev) override;
    void dropEvent(QDropEvent* ev) override;

private slots:
    void retranslateUi();
    void updateTitle(const QString& author, const QString& newName);
    void updateUserCount(int numPeers);

public:
    GroupId groupId;

private:
    std::shared_ptr<GroupChatroom> chatroom;
    std::function<bool()> renameOffered;
};
