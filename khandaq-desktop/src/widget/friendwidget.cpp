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

#include "friendwidget.h"

#include "circlewidget.h"
#include "groupwidget.h"
#include "maskablepixmapwidget.h"

#include "src/core/core.h"
#include "src/friendlist.h"
#include "src/model/chatroom/friendchatroom.h"
#include "src/model/friend.h"
#include "src/model/group.h"
#include "src/model/names/namerules.h"
#include "src/model/status.h"
#include "src/persistence/settings.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/form/chatform.h"
#include "src/widget/style.h"
#include "src/widget/tool/croppinglabel.h"
#include "src/widget/widget.h"

#include <QApplication>
#include <QBitmap>
#include <QContextMenuEvent>
#include <QDrag>
#include <QFileDialog>
#include <QLineEdit>
#include <QMenu>
#include <QMimeData>
#include <QPointer>

#include <cassert>

/**
 * @class FriendWidget
 *
 * Widget, which displays brief information about friend.
 * For example, used on friend list.
 * When you click should open the chat with friend. Widget has a context menu.
 */
FriendWidget::FriendWidget(std::shared_ptr<FriendChatroom> chatroom_, bool compact_,
    Settings& settings_, Style& style_)
    : GenericChatroomWidget(compact_, settings_, style_)
    , chatroom{chatroom_}
    , isDefaultAvatar{true}
    , settings{settings_}
{
    avatar->setPixmap(QPixmap(":/img/contact.svg"));
    statusPic.setPixmap(QPixmap(Status::getIconPath(Status::Status::Offline)));
    statusPic.setMargin(3);

    auto frnd = chatroom->getFriend();
    nameLabel->setText(frnd->getDisplayedName());
    // update alias when edited
    connect(nameLabel, &CroppingLabel::editFinished, frnd, &Friend::setAlias);
    // update on changes of the displayed name
    connect(frnd, &Friend::displayedNameChanged, nameLabel, &CroppingLabel::setText);
    connect(chatroom.get(), &FriendChatroom::activeChanged, this, &FriendWidget::setActive);
    statusMessageLabel->setTextFormat(Qt::PlainText);
}

/**
 * @brief FriendWidget::contextMenuEvent
 * @param event Describe a context menu event
 *
 * Default context menu event handler.
 * Redirect all event information to the signal.
 */
void FriendWidget::contextMenuEvent(QContextMenuEvent* event)
{
    emit contextMenuCalled(event);
}

/**
 * @brief FriendWidget::onContextMenuCalled
 * @param event Redirected from native contextMenuEvent
 *
 * Context menu handler. Always should be called to FriendWidget from FriendList
 */
void FriendWidget::onContextMenuCalled(QContextMenuEvent* event)
{
    showContextMenu(event->globalPos());
}

void FriendWidget::setInGroup(std::function<bool(const Group& group, const ToxPk& friendPk)> asked)
{
    inGroup = std::move(asked);
}

void FriendWidget::showContextMenu(const QPoint& globalPos, const Air::RowFacts& facts,
                                   const QMap<Air::RowItem, QAction*>& given)
{
    using AirStrings::Text;
    if (!active) {
        setBackgroundRole(QPalette::Highlight);
    }

    installEventFilter(this); // Disable leave event.

    QMenu menu;
    // KHANDAQ (parity CNT-12, docs/MESSAGE-MENU.md 5.3): what only a computer has, between Rename
    // and the items that cannot be taken back.
    bool ownAdded = false;
    const auto addOwn = [this, &menu, &ownAdded] {
        if (ownAdded) {
            return;
        }
        ownAdded = true;
        auto autoAccept =
            menu.addAction(tr("Auto accept files from this friend", "context menu entry"));
        autoAccept->setCheckable(true);
        autoAccept->setChecked(!chatroom->autoAcceptEnabled());
        connect(autoAccept, &QAction::triggered, this, &FriendWidget::changeAutoAccept);
        if (chatroom->possibleToOpenInNewWindow()) {
            const auto openChatWindow = menu.addAction(tr("Open chat in new window"));
            connect(openChatWindow, &QAction::triggered, [=]() { emit newWindowOpened(this); });
        }
        if (chatroom->canBeRemovedFromWindow()) {
            const auto removeChatWindow = menu.addAction(tr("Remove chat from this window"));
            connect(removeChatWindow, &QAction::triggered, this, &FriendWidget::removeChatWindow);
        }
        menu.addSeparator();
    };

    for (const Air::RowItem item : Air::rowItems(facts)) {
        if (Air::rowItemIsLast(item)) {
            addOwn();
        }
        if (QAction* const action = given.value(item, nullptr)) {
            menu.addAction(action);
            continue;
        }
        switch (item) {
        case Air::RowItem::Wallpaper: {
            // KHANDAQ (task 16, stage 3, part 2): the chat opens with its Wallpaper page over it.
            const auto wallpaper = menu.addAction(AirStrings::text(Text::WallpaperMenu));
            connect(wallpaper, &QAction::triggered, this,
                    [this] { emit wallpaperRequested(this); });
            break;
        }
        case Air::RowItem::Info: {
            // KHANDAQ (task 19A, 03.12.2026): the dossier of the chat, not qTox's window of its
            // own.
            const auto details = menu.addAction(AirStrings::text(Text::RowInfo));
            connect(details, &QAction::triggered, this, [this] { emit detailsRequested(this); });
            break;
        }
        case Air::RowItem::InviteToGroup:
            addInviteMenu(menu);
            break;
        case Air::RowItem::Rename: {
            const auto setAlias = menu.addAction(AirStrings::text(Text::DossierRename));
            connect(setAlias, &QAction::triggered, this, &FriendWidget::editAlias);
            break;
        }
        case Air::RowItem::RemoveContact:
            if (chatroom->friendCanBeRemoved()) {
                const auto friendPk = chatroom->getFriend()->getPublicKey();
                const auto removeAction =
                    menu.addAction(AirStrings::text(AirStrings::Text::ContactRemove));
                connect(removeAction, &QAction::triggered, this,
                        [=]() { emit removeFriend(friendPk); }, Qt::QueuedConnection);
            }
            break;
        default:
            // The Air list's own (Pin, Mute notifications, the favourite, Select, Delete).
            break;
        }
    }
    addOwn();

    menu.exec(globalPos);

    removeEventFilter(this);

    if (!active) {
        setBackgroundRole(QPalette::Window);
    }
}

void FriendWidget::addInviteMenu(QMenu& menu)
{
    QMenu* inviteMenu =
        menu.addMenu(tr("Invite to group", "Menu to invite a friend to a groupchat"));
    const auto newGroupAction = inviteMenu->addAction(tr("To new group"));
    connect(newGroupAction, &QAction::triggered, this,
            [this] { emit newGroupRequested(chatroom->getFriend()->getPublicKey()); });
    inviteMenu->addSeparator();

    const ToxPk contactKey = chatroom->getFriend()->getPublicKey();
    for (const auto& group : chatroom->getGroups()) {
        // KHANDAQ (29.11.2026, inbox #70): a group the contact is in already cannot be chosen.
        const bool member = group.group && inGroup && inGroup(*group.group, contactKey);
        // KHANDAQ (names, 30.11.2026): a menu reads "&" as the mark of a shortcut: doubled, it
        // is the character.
        QString groupName = Names::isolate(group.name);
        groupName.replace(QLatin1Char('&'), QStringLiteral("&&"));
        const QString item = tr("Invite to group '%1'").arg(groupName);
        const auto groupAction = inviteMenu->addAction(
            member ? AirStrings::text(AirStrings::Text::InviteMenuAlreadyMember).arg(item) : item);
        groupAction->setEnabled(!member);
        // KHANDAQ (0.2.60): offline too, the way New group and the dossier invite (Widget): the
        // invitation went past the queue for the contacts offline, and the menu was disabled then.
        // The menu runs the events, so the group may be gone by the time it is chosen.
        const QPointer<Group> chosen = group.group;
        connect(groupAction, &QAction::triggered, this, [this, chosen] {
            if (chosen) {
                emit groupInviteRequested(chosen);
            }
        });
    }
    // KHANDAQ (task 19A, 03.12.2026): no "Move to circle...": the list shows no circles, so a move
    // changed nothing anyone sees.
}

void FriendWidget::editAlias()
{
    if (isVisible()) {
        nameLabel->editBegin();
        return;
    }

    // KHANDAQ (0.2.60): the same field as Rename in the dossier, in the head of the chat, instead of a
    // dialog of its own.
    emit renameRequested(this);
}

void FriendWidget::removeChatWindow()
{
    chatroom->removeFriendFromDialogs();
}

void FriendWidget::changeAutoAccept(bool enable)
{
    if (enable) {
        const auto oldDir = chatroom->getAutoAcceptDir();
        const auto newDir =
            QFileDialog::getExistingDirectory(Q_NULLPTR,
                                              tr("Choose an auto accept directory", "popup title"),
                                              oldDir);
        chatroom->setAutoAcceptDir(newDir);
    } else {
        chatroom->disableAutoAccept();
    }
}
void FriendWidget::setAsActiveChatroom()
{
    setActive(true);
}

void FriendWidget::setAsInactiveChatroom()
{
    setActive(false);
}

void FriendWidget::setActive(bool active_)
{
    GenericChatroomWidget::setActive(active_);
    if (isDefaultAvatar) {
        const auto uri =
            active ? QStringLiteral(":img/contact_dark.svg") : QStringLiteral(":img/contact.svg");
        avatar->setPixmap(QPixmap{uri});
    }
}

void FriendWidget::updateStatusLight()
{
    const auto frnd = chatroom->getFriend();
    const bool event = frnd->getEventFlag();
    statusPic.setPixmap(QPixmap(Status::getIconPath(frnd->getStatus(), event)));

    if (event) {
        const Settings& s = settings;
        const uint32_t circleId = s.getFriendCircleID(frnd->getPublicKey());
        CircleWidget* circleWidget = CircleWidget::getFromID(circleId);
        if (circleWidget) {
            circleWidget->setExpanded(true);
        }

        emit updateFriendActivity(*frnd);
    }

    statusPic.setMargin(event ? 1 : 3);
}

QString FriendWidget::getStatusString() const
{
    const auto frnd = chatroom->getFriend();
    const int status = static_cast<int>(frnd->getStatus());
    const bool event = frnd->getEventFlag();

    // Not kept in a static: the window title says it, and it follows a change of language. No
    // friend is ever Blocked (Core gives the other five): its place stays, with no words.
    const QVector<QString> names = {tr("Online"),  tr("Away"), tr("Busy"),
                                    tr("Offline"), QString(),  tr("Negotiating")};

    return event ? tr("New message") : names.value(status);
}

const Friend* FriendWidget::getFriend() const
{
    return chatroom->getFriend();
}

const Chat* FriendWidget::getChat() const
{
    return getFriend();
}

bool FriendWidget::isFriend() const
{
    return true;
}

bool FriendWidget::isGroup() const
{
    return false;
}

bool FriendWidget::isOnline() const
{
    const auto frnd = getFriend();
    return Status::isOnline(frnd->getStatus());
}

bool FriendWidget::widgetIsVisible() const
{
    return isVisible();
}

QString FriendWidget::getNameItem() const
{
    return nameLabel->fullText();
}

QDateTime FriendWidget::getLastActivity() const
{
    const auto frnd = chatroom->getFriend();
    return settings.getFriendActivity(frnd->getPublicKey());
}

QWidget *FriendWidget::getWidget()
{
    return this;
}

void FriendWidget::setWidgetVisible(bool visible)
{
    setVisible(visible);
}

int FriendWidget::getCircleId() const
{
    return chatroom->getCircleId();
}

void FriendWidget::resetEventFlags()
{
    chatroom->resetEventFlags();
}

void FriendWidget::onAvatarSet(const ToxPk& friendPk, const QPixmap& pic)
{
    const auto frnd = chatroom->getFriend();
    if (friendPk != frnd->getPublicKey()) {
        return;
    }

    isDefaultAvatar = false;
    avatar->setPixmap(pic);
}

void FriendWidget::onAvatarRemoved(const ToxPk& friendPk)
{
    const auto frnd = chatroom->getFriend();
    if (friendPk != frnd->getPublicKey()) {
        return;
    }

    isDefaultAvatar = true;

    const QString path = QString(":/img/contact%1.svg").arg(isActive() ? QStringLiteral("_dark") : QString());
    avatar->setPixmap(QPixmap(path));
}

void FriendWidget::mousePressEvent(QMouseEvent* ev)
{
    if (ev->button() == Qt::LeftButton) {
        dragStartPos = ev->pos();
    }

    GenericChatroomWidget::mousePressEvent(ev);
}

void FriendWidget::mouseMoveEvent(QMouseEvent* ev)
{
    if (!(ev->buttons() & Qt::LeftButton)) {
        return;
    }

    const int distance = (dragStartPos - ev->pos()).manhattanLength();
    if (distance > QApplication::startDragDistance()) {
        QMimeData* mdata = new QMimeData;
        const Friend* frnd = getFriend();
        mdata->setText(frnd->getDisplayedName());
        mdata->setData("toxPk", frnd->getPublicKey().getByteArray());

        QDrag* drag = new QDrag(this);
        drag->setMimeData(mdata);
        drag->setPixmap(avatar->getPixmap());
        drag->exec(Qt::CopyAction | Qt::MoveAction);
    }
}
