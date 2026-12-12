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

#include "groupwidget.h"

#include <QApplication>
#include <QClipboard>
#include <QContextMenuEvent>
#include <QDrag>
#include <QDragEnterEvent>
#include <QInputDialog>
#include <QLineEdit>
#include <QMenu>
#include <QMimeData>
#include <QPalette>

#include "maskablepixmapwidget.h"
#include "form/groupchatform.h"
#include "src/core/core.h"
#include "src/model/air/aircommunity.h"
#include "src/model/friend.h"
#include "src/friendlist.h"
#include "src/model/group.h"
#include "src/model/status.h"
#include "src/grouplist.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/friendwidget.h"
#include "src/widget/style.h"
#include "src/widget/translator.h"
#include "src/widget/widget.h"
#include "tool/croppinglabel.h"

GroupWidget::GroupWidget(std::shared_ptr<GroupChatroom> chatroom_, bool compact_,
    Settings& settings_, Style& style_)
    : GenericChatroomWidget(compact_, settings_, style_)
    , groupId{chatroom_->getGroup()->getPersistentId()}
    , chatroom{chatroom_}
{
    avatar->setPixmap(Style::scaleSvgImage(":img/group.svg", avatar->width(), avatar->height()));
    statusPic.setPixmap(QPixmap(Status::getIconPath(Status::Status::Online)));
    statusPic.setMargin(3);

    Group* g = chatroom->getGroup();
    nameLabel->setText(g->getDisplayedName());

    updateUserCount(g->getPeersCount());
    setAcceptDrops(true);

    connect(g, &Group::titleChanged, this, &GroupWidget::updateTitle);
    connect(g, &Group::numPeersChanged, this, &GroupWidget::updateUserCount);
    connect(nameLabel, &CroppingLabel::editFinished, g, &Group::setName);
    Translator::registerHandler(std::bind(&GroupWidget::retranslateUi, this), this);
}

GroupWidget::~GroupWidget()
{
    Translator::unregister(this);
}

void GroupWidget::updateTitle(const QString& author, const QString& newName)
{
    std::ignore = author;
    nameLabel->setText(newName);
}

void GroupWidget::contextMenuEvent(QContextMenuEvent* event)
{
    // The row in a chat window: its own items; its key is offered, as it was.
    Air::RowFacts facts;
    facts.kind = Air::Community::isCommunity(groupId.getByteArray()) ? Air::RowKind::Community
                                                                      : Air::RowKind::Group;
    facts.renames = offersRename();
    facts.sharesKey = true;
    showContextMenu(event->globalPos(), facts);
}

void GroupWidget::showContextMenu(const QPoint& globalPos, const Air::RowFacts& facts,
                                  const QMap<Air::RowItem, QAction*>& given)
{
    using AirStrings::Text;
    if (!active) {
        setBackgroundRole(QPalette::Highlight);
    }

    installEventFilter(this); // Disable leave event.

    QMenu menu(this);
    // KHANDAQ (parity CNT-12, docs/MESSAGE-MENU.md 5.3): the windows, a computer's, between Rename
    // and the items that cannot be taken back.
    bool ownAdded = false;
    const auto addOwn = [this, &menu, &ownAdded] {
        if (ownAdded) {
            return;
        }
        ownAdded = true;
        if (chatroom->possibleToOpenInNewWindow()) {
            QAction* const openChatWindow = menu.addAction(tr("Open chat in new window"));
            connect(openChatWindow, &QAction::triggered, this,
                    [this] { emit newWindowOpened(this); });
        }
        if (chatroom->canBeRemovedFromWindow()) {
            QAction* const removeChatWindow = menu.addAction(tr("Remove chat from this window"));
            connect(removeChatWindow, &QAction::triggered, this,
                    [this] { chatroom->removeGroupFromDialogs(); });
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
            // KHANDAQ (task 16, stage 3, part 2): the group opens with its Wallpaper page over it.
            QAction* const wallpaper = menu.addAction(AirStrings::text(Text::WallpaperMenu));
            connect(wallpaper, &QAction::triggered, this,
                    [this] { emit wallpaperRequested(this); });
            break;
        }
        case Air::RowItem::Info: {
            QAction* const details = menu.addAction(AirStrings::text(Text::RowInfo));
            connect(details, &QAction::triggered, this, [this] { emit detailsRequested(this); });
            break;
        }
        case Air::RowItem::CopyGroupId: {
            QAction* const copyGroupId = menu.addAction(tr("Copy Group ID"));
            connect(copyGroupId, &QAction::triggered, this,
                    [this] { QApplication::clipboard()->setText(groupId.toString()); });
            break;
        }
        case Air::RowItem::Rename: {
            QAction* const setTitle = menu.addAction(AirStrings::text(Text::DossierRename));
            connect(setTitle, &QAction::triggered, this, &GroupWidget::editName);
            break;
        }
        case Air::RowItem::LeaveGroup: {
            // KHANDAQ (task 19C, G-08): Leave the group, the words of the phones and of the
            // dossier.
            QAction* const quitGroup =
                menu.addAction(AirStrings::text(AirStrings::Text::GroupLeave));
            connect(quitGroup, &QAction::triggered, this, [this] { emit removeGroup(groupId); });
            break;
        }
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

bool GroupWidget::offersRename() const
{
    return (!renameOffered || renameOffered())
           && !Air::Community::isCommunity(groupId.getByteArray());
}

void GroupWidget::setRenameOffered(std::function<bool()> offered)
{
    renameOffered = std::move(offered);
}

void GroupWidget::mousePressEvent(QMouseEvent* ev)
{
    if (ev->button() == Qt::LeftButton) {
        dragStartPos = ev->pos();
    }

    GenericChatroomWidget::mousePressEvent(ev);
}

void GroupWidget::mouseMoveEvent(QMouseEvent* ev)
{
    if (!(ev->buttons() & Qt::LeftButton)) {
        return;
    }

    if ((dragStartPos - ev->pos()).manhattanLength() > QApplication::startDragDistance()) {
        QMimeData* mdata = new QMimeData;
        const Group* group = getGroup();
        mdata->setText(group->getName());
        mdata->setData("groupId", group->getPersistentId().getByteArray());

        QDrag* drag = new QDrag(this);
        drag->setMimeData(mdata);
        drag->setPixmap(avatar->getPixmap());
        drag->exec(Qt::CopyAction | Qt::MoveAction);
    }
}

void GroupWidget::updateUserCount(int numPeers)
{
    statusMessageLabel->setText(tr("%n user(s) in chat", "Number of users in chat", numPeers));
}

void GroupWidget::setAsActiveChatroom()
{
    setActive(true);
    avatar->setPixmap(Style::scaleSvgImage(":img/group_dark.svg", avatar->width(), avatar->height()));
}

void GroupWidget::setAsInactiveChatroom()
{
    setActive(false);
    avatar->setPixmap(Style::scaleSvgImage(":img/group.svg", avatar->width(), avatar->height()));
}

void GroupWidget::updateStatusLight()
{
    Group* g = chatroom->getGroup();

    const bool event = g->getEventFlag();
    statusPic.setPixmap(QPixmap(Status::getIconPath(Status::Status::Online, event)));
    statusPic.setMargin(event ? 1 : 3);
}

QString GroupWidget::getStatusString() const
{
    if (chatroom->hasNewMessage()) {
        return tr("New Message");
    } else {
        return tr("Online");
    }
}

void GroupWidget::editName()
{
    if (isVisible()) {
        nameLabel->editBegin();
        return;
    }

    Group* group = chatroom->getGroup();
    // KHANDAQ (inbox #13, 27.11): titled Rename, as the menu item that opens it.
    bool accepted = false;
    const QString name =
        QInputDialog::getText(window(), AirStrings::text(AirStrings::Text::DossierRename),
                              AirStrings::text(AirStrings::Text::GroupNamePrompt),
                              QLineEdit::Normal, group->getName(), &accepted);
    if (accepted && !name.trimmed().isEmpty()) {
        group->setName(name.trimmed());
    }
}

bool GroupWidget::isFriend() const
{
    return false;
}

bool GroupWidget::isGroup() const
{
    return true;
}

QString GroupWidget::getNameItem() const
{
    return nameLabel->fullText();
}

bool GroupWidget::isOnline() const
{
    return true;
}

bool GroupWidget::widgetIsVisible() const
{
    return isVisible();
}

QDateTime GroupWidget::getLastActivity() const
{
    return QDateTime::currentDateTime();
}

QWidget *GroupWidget::getWidget()
{
    return this;
}

void GroupWidget::setWidgetVisible(bool visible)
{
    setVisible(visible);
}

// TODO: Remove
Group* GroupWidget::getGroup() const
{
    return chatroom->getGroup();
}

const Chat* GroupWidget::getChat() const
{
    return getGroup();
}

void GroupWidget::resetEventFlags()
{
    chatroom->resetEventFlags();
}

void GroupWidget::dragEnterEvent(QDragEnterEvent* ev)
{
    if (!ev->mimeData()->hasFormat("toxPk")) {
        return;
    }
    const ToxPk pk{ev->mimeData()->data("toxPk")};
    if (chatroom->friendExists(pk)) {
        ev->acceptProposedAction();
    }

    if (!active) {
        setBackgroundRole(QPalette::Highlight);
    }
}

void GroupWidget::dragLeaveEvent(QDragLeaveEvent* event)
{
    std::ignore = event;
    if (!active) {
        setBackgroundRole(QPalette::Window);
    }
}

void GroupWidget::dropEvent(QDropEvent* ev)
{
    if (!ev->mimeData()->hasFormat("toxPk")) {
        return;
    }
    const ToxPk pk{ev->mimeData()->data("toxPk")};
    if (!chatroom->friendExists(pk)) {
        return;
    }

    // KHANDAQ (0.2.60): Widget invites them as the menu of a contact does, now or once they are
    // online; GroupChatroom asked a contact online only and left the others out in silence.
    emit inviteRequested(pk);

    if (!active) {
        setBackgroundRole(QPalette::Window);
    }
}

void GroupWidget::setName(const QString& name)
{
    nameLabel->setText(name);
}

void GroupWidget::retranslateUi()
{
    const Group* group = chatroom->getGroup();
    updateUserCount(group->getPeersCount());
}
