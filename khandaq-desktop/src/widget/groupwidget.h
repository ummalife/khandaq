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
#include "src/model/air/airmessagemenu.h"

#include <functional>
#include <memory>

#include <QMap>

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
     * The menu of the group's row at globalPos. KHANDAQ (parity CNT-12, X-1): the items and the
     * order of docs/MESSAGE-MENU.md 5.1 for facts (Air::rowItems): Copy Group ID only for a group
     * that shares its key, Rename while our role may change the name. given, owned by the caller,
     * holds what the Air list keeps (Pin, Mute notifications, the favourite, Select, Leave the
     * group, Delete); an item neither given nor the row's own is left out. The desktop's own items
     * (5.3) stand between Rename and the last items, which follow a separator.
     */
    void showContextMenu(const QPoint& globalPos, const Air::RowFacts& facts,
                         const QMap<Air::RowItem, QAction*>& given = {});
    /**
     * Rename, as in the dossier: while our role may change the name (setRenameOffered), and never
     * for Khandaq Community, whose name never changes (Group::setName).
     */
    bool offersRename() const;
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
    /** KHANDAQ (parity CNT-12): Info from the menu of the list: the group, its dossier open. */
    void detailsRequested(GroupWidget* widget);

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
