/*
    Copyright © 2019 by The qTox Project Contributors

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
#include "src/core/toxpk.h"
#include "src/model/air/airmessagemenu.h"
#include "src/model/friendlist/ifriendlistitem.h"

#include <functional>
#include <memory>

#include <QMap>

class FriendChatroom;
class Group;
class QMenu;
class QPixmap;
class MaskablePixmapWidget;
class CircleWidget;
class Settings;
class Style;

class FriendWidget : public GenericChatroomWidget, public IFriendListItem
{
    Q_OBJECT
public:
    FriendWidget(std::shared_ptr<FriendChatroom> chatroom, bool compact_,
        Settings& settings, Style& style);

    void contextMenuEvent(QContextMenuEvent* event) final;
    /**
     * The menu of the friend's row at globalPos. KHANDAQ (parity CNT-12, X-1): the items and the
     * order of docs/MESSAGE-MENU.md 5.1 for facts (Air::rowItems). given, owned by the caller,
     * holds what the Air list keeps (Pin, Mute notifications, the favourite, Select, Delete); an
     * item neither given nor the row's own is left out. The desktop's own items (5.3) stand
     * between Rename and the last items, which follow a separator.
     */
    void showContextMenu(const QPoint& globalPos, const Air::RowFacts& facts = {},
                         const QMap<Air::RowItem, QAction*>& given = {});
    /**
     * KHANDAQ (29.11.2026, inbox #70): asked as the menu opens whether the contact is in a group
     * already (GroupChatForm::isInGroup): "Invite to group" shows that group as an item that cannot
     * be chosen. Without it, every group can be chosen.
     */
    void setInGroup(std::function<bool(const Group& group, const ToxPk& friendPk)> asked);
    void setAsActiveChatroom() final;
    void setAsInactiveChatroom() final;
    void updateStatusLight() final;
    void resetEventFlags() final;
    QString getStatusString() const final;
    const Friend* getFriend() const final;
    const Chat* getChat() const final;

    bool isFriend() const final;
    bool isGroup() const final;
    bool isOnline() const final;
    bool widgetIsVisible() const final;
    QString getNameItem() const final;
    QDateTime getLastActivity() const final;
    int getCircleId() const final;
    QWidget* getWidget() final;
    void setWidgetVisible(bool visible) final;

signals:
    void friendWidgetClicked(FriendWidget* widget);
    void removeFriend(const ToxPk& friendPk);
    void copyFriendIdToClipboard(const ToxPk& friendPk);
    /** "To new group": New group opens with this contact chosen for the invitations. */
    void newGroupRequested(const ToxPk& friendPk);
    /** A group chosen under "Invite to group": the invitation goes now or waits on this device. */
    void groupInviteRequested(Group* group);
    /** Rename from the menu of the list: the chat opens with its name being edited in its head. */
    void renameRequested(FriendWidget* widget);
    void contextMenuCalled(QContextMenuEvent* event);
    /**
     * KHANDAQ (task 19A, 03.12.2026): Show details from the menu of the list: the chat opens with
     * its dossier unfolded.
     */
    void detailsRequested(FriendWidget* widget);
    /**
     * KHANDAQ (task 16, stage 3, part 2): Wallpaper from the menu of the list: the chat opens with its
     * Wallpaper page over it.
     */
    void wallpaperRequested(FriendWidget* widget);
    void updateFriendActivity(Friend& frnd);

public slots:
    void onAvatarSet(const ToxPk& friendPk, const QPixmap& pic);
    void onAvatarRemoved(const ToxPk& friendPk);
    void onContextMenuCalled(QContextMenuEvent* event);
    /** Edits the alias in place, or in a dialog while the old list row is hidden. */
    void editAlias();
    void setActive(bool active_);

protected:
    void mousePressEvent(QMouseEvent* ev) override;
    void mouseMoveEvent(QMouseEvent* ev) override;
    void setFriendAlias();

private slots:
    void removeChatWindow();
    void changeAutoAccept(bool enable);

private:
    /**
     * Invite to group: To new group, then each group, one the contact is in already shown and not
     * chosen (MESSAGE-MENU.md 5.1).
     */
    void addInviteMenu(QMenu& menu);

public:
    std::shared_ptr<FriendChatroom> chatroom;
    bool isDefaultAvatar;
    Settings& settings;

private:
    std::function<bool(const Group& group, const ToxPk& friendPk)> inGroup;
};
