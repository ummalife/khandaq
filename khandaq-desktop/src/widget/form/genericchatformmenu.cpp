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

/*
 * KHANDAQ (wave 1, 30.11.2026): the menu of a message as Telegram's, the pinned message and the
 * choice of messages of every conversation (spec-wave1 B). A part of GenericChatForm of its own, so
 * that the form keeps the lines it had: the transcript (ChatWidget) only says which entries it
 * shows where (shownEntries), the rest stands here and in the parts it uses (ChatSelection,
 * AirMessagePopup, AirPinnedBar, AirSelectionGutter, AirSelectionBar).
 */

#include "genericchatform.h"

#include "src/chatlog/chatselection.h"
#include "src/chatlog/chatwidget.h"
#include "src/core/core.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airmessagemenu.h"
#include "src/model/imessagedispatcher.h"
#include "src/persistence/settings.h"
#include "src/widget/air/aircomposer.h"
#include "src/widget/air/airlocal.h"
#include "src/widget/air/airmessagepopup.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airpinnedbar.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/tool/chattextedit.h"

#include <QClipboard>
#include <QFileInfo>
#include <QGuiApplication>
#include <QHBoxLayout>
#include <QImage>
#include <QMouseEvent>
#include <QScrollBar>
#include <QShortcut>
#include <QVBoxLayout>

#include <algorithm>
#include <functional>
#include <memory>
#include <tuple>

using AirText = AirStrings::Text;

namespace {
/** Hands the events of the object it watches to a function, which says whether it took them. */
class EventCatcher : public QObject
{
public:
    EventCatcher(std::function<bool(QEvent*)> handle_, QObject* parent)
        : QObject(parent)
        , handle{std::move(handle_)}
    {
    }

protected:
    bool eventFilter(QObject* watched, QEvent* event) override
    {
        std::ignore = watched;
        return handle(event);
    }

private:
    std::function<bool(QEvent*)> handle;
};

/** A file of the transcript that is whole on this device. */
bool fileIsHere(const ToxFile& file)
{
    return file.status == ToxFile::FINISHED && !file.filePath.isEmpty()
           && QFileInfo(file.filePath).isFile();
}

/** What the pinned bar says of its entry: the start of its words, or what kind of file it is. */
QString previewOf(const Air::PinnedFound& found)
{
    return found.file ? AirStrings::fileWords(found.content)
                      : AirStrings::messageWords(found.content);
}
} // namespace

void GenericChatForm::setUpMessageMenu()
{
    // The actions on a message leave the menu of the chat for the menu of the message; they stay
    // on the form, with their shortcuts (Alt+Q quotes).
    for (QAction* action :
         {replyAction, reactMenu->menuAction(), editEntryAction, quoteAction, copyLinkAction}) {
        menu.removeAction(action);
    }

    selection = new ChatSelection(this);
    pinnedBar = new AirPinnedBar(this);
    pinnedBar->hide();
    selectionGutter = new AirSelectionGutter(*selection, this);
    selectionGutter->hide();
    selectionBar = new AirSelectionBar(this);
    selectionBar->hide();
    // The pinned bar over the transcript, the marks of a choice at its start, the bar of the
    // choice in place of the field. They take the one place of the transcript in the column, whose
    // items the forms count (ChatForm puts its tray at 3, under the transcript).
    const int at = contentLayout->indexOf(chatWidget);
    contentLayout->removeWidget(chatWidget);
    auto* const transcriptRow = new QHBoxLayout();
    transcriptRow->setContentsMargins(0, 0, 0, 0);
    transcriptRow->setSpacing(0);
    transcriptRow->addWidget(selectionGutter);
    transcriptRow->addWidget(chatWidget, 1);
    auto* const transcriptColumn = new QVBoxLayout();
    transcriptColumn->setContentsMargins(0, 0, 0, 0);
    transcriptColumn->setSpacing(0);
    transcriptColumn->addWidget(pinnedBar);
    transcriptColumn->addLayout(transcriptRow, 1);
    contentLayout->insertLayout(at, transcriptColumn, 1);
    contentLayout->insertWidget(contentLayout->indexOf(composer), selectionBar);

    connect(pinnedBar, &QAbstractButton::clicked, this, [this] {
        // The message is shown where it stands, loaded when it is not (ChatWidget::showEntry).
        Air::PinnedFound found;
        if (pinStore && Air::findPinned(chatLog, pinStore->pinnedMessage(pinChatId), &found)) {
            chatWidget->showEntry(chatLog.idxOf(found.place));
        } else {
            refreshPinnedBar();
        }
    });
    connect(pinnedBar, &AirPinnedBar::unpinRequested, this, &GenericChatForm::unpinMessage);
    connect(&chatLog, &IChatLog::itemUpdated, this, [this](ChatLogIdx idx) {
        // A message deleted leaves the choice, and its pin goes; an edit shows in the bar.
        if (selection->contains(idx) && !chatLog.isShown(idx)) {
            selection->forget(idx);
        }
        if (pinShown && pinnedPlace.row < 0 && idx == pinnedPlace.idx) {
            refreshPinnedBar();
        }
    });
    // Its author may delete a message the conversation has not loaded.
    connect(&chatLog, &IChatLog::targetDeleted, this, [this] {
        if (pinShown) {
            refreshPinnedBar();
        }
    });

    connect(selection, &ChatSelection::changed, this, &GenericChatForm::refreshSelection);
    connect(selectionGutter, &AirSelectionGutter::toggled, selection, &ChatSelection::toggle);
    // KHANDAQ (30.11.2026, inbox #72, K-01 rule f): the chosen messages go in the order the
    // transcript shows them; in a group a row relayed after newer ones stands at its time.
    const auto chosenAsShown = [this] {
        return selection->inOrder([this](ChatLogIdx idx, ChatLogIdx other) {
            return chatWidget->standsBefore(idx, other);
        });
    };
    connect(selectionBar, &AirSelectionBar::forwardRequested, this,
            [this, chosenAsShown] { forwardEntries(chosenAsShown()); });
    connect(selectionBar, &AirSelectionBar::deleteRequested, this,
            [this, chosenAsShown] { askToDeleteEntries(chosenAsShown()); });
    connect(selectionBar, &AirSelectionBar::copyRequested, this, [this, chosenAsShown] {
        QStringList words;
        for (const ChatLogIdx idx : chosenAsShown()) {
            const ChatLogItem& item = chatLog.at(idx);
            if (item.getContentType() == ChatLogItem::ContentType::message) {
                words.append(AirStrings::transcriptWords(item.getContentAsMessage().message.content));
            }
        }
        QGuiApplication::clipboard()->setText(ChatSelection::copiedText(words));
        selection->end();
    });
    connect(selectionBar, &AirSelectionBar::cancelRequested, selection, &ChatSelection::end);
    selectionEscape = new QShortcut(QKeySequence(Qt::Key_Escape), this);
    selectionEscape->setContext(Qt::WidgetWithChildrenShortcut);
    selectionEscape->setEnabled(false);
    connect(selectionEscape, &QShortcut::activated, selection, &ChatSelection::end);

    // While messages are chosen a click on one chooses it, or takes it away, and nothing else.
    const auto pressed = std::make_shared<bool>(false);
    selectionClicks = new EventCatcher(
        [this, pressed](QEvent* event) {
            if (!selection->isActive()) {
                return false;
            }
            switch (event->type()) {
            case QEvent::Resize:
                placeSelectionMarks();
                return false;
            case QEvent::MouseButtonPress:
            case QEvent::MouseButtonDblClick: {
                const auto* const mouse = static_cast<QMouseEvent*>(event);
                ChatLogIdx idx{0};
                if (mouse->button() != Qt::LeftButton
                    || !chatWidget->entryAtGlobalPos(mouse->globalPos(), idx)
                    || !opensMessageMenu(idx)) {
                    return false;
                }
                if (event->type() == QEvent::MouseButtonPress) {
                    selection->toggle(idx);
                }
                *pressed = true;
                return true;
            }
            case QEvent::MouseButtonRelease:
                if (*pressed) {
                    *pressed = false;
                    return true;
                }
                return false;
            default:
                return false;
            }
        },
        this);
    chatWidget->viewport()->installEventFilter(selectionClicks);
    connect(chatWidget->verticalScrollBar(), &QScrollBar::valueChanged, this,
            &GenericChatForm::placeSelectionMarks);
    connect(chatWidget, &ChatWidget::renderFinished, this, &GenericChatForm::placeSelectionMarks);
}

void GenericChatForm::setPinStore(AirLocal* store, const QString& chatEntryId)
{
    pinStore = store;
    pinChatId = chatEntryId;
    refreshPinnedBar();
}

void GenericChatForm::sendForwardedText(const QString& text)
{
    const QString refusal = forwardRefusal();
    if (!refusal.isEmpty()) {
        AirToast::post(this, refusal);
        return;
    }
    messageDispatcher.sendMessage(false, text);
    personSent();
}

void GenericChatForm::sendForwardedFile(const QString& path)
{
    sendPreparedFiles(QStringList{path});
}

QString GenericChatForm::forwardRefusal() const
{
    return QString();
}

bool GenericChatForm::opensMessageMenu(ChatLogIdx idx) const
{
    if (idx < chatLog.getFirstIdx() || idx >= chatLog.getNextIdx() || !chatLog.isShown(idx)) {
        return false;
    }
    const ChatLogItem::ContentType type = chatLog.at(idx).getContentType();
    return type == ChatLogItem::ContentType::message
           || type == ChatLogItem::ContentType::fileTransfer;
}

Air::MessageFacts GenericChatForm::messageFacts(ChatLogIdx idx) const
{
    Air::MessageFacts facts;
    const ChatLogItem& item = chatLog.at(idx);
    facts.ours = replyAuthorOf(item).self;
    facts.canReply = canReplyTo(idx) || repliesElsewhere(idx);
    facts.editable = editsFromMenu(idx);
    facts.pinned = isPinnedEntry(idx);
    // The desktop has no translator of its own (spec-wave1 B, item 5).
    facts.canTranslate = false;
    if (item.getContentType() == ChatLogItem::ContentType::fileTransfer) {
        const ToxFile& file = item.getContentAsFile().file;
        facts.kind = Air::fileKindOf(file.fileName) == Air::FileKind::Photo ? Air::MessageKind::Photo
                                                                             : Air::MessageKind::File;
        facts.ready = fileIsHere(file);
    } else {
        const ChatLogMessage& message = item.getContentAsMessage();
        facts.kind = Air::MessageKind::Text;
        facts.hasWords = !AirStrings::transcriptWords(message.message.content).trimmed().isEmpty();
        facts.ready = message.state == MessageState::complete;
    }
    return facts;
}

bool GenericChatForm::editsFromMenu(ChatLogIdx idx) const
{
    return canEdit(idx);
}

bool GenericChatForm::canReportEntry(ChatLogIdx idx)
{
    std::ignore = idx;
    return false;
}

void GenericChatForm::reportEntry(ChatLogIdx idx)
{
    std::ignore = idx;
}

Air::DeleteFacts GenericChatForm::deleteFacts(ChatLogIdx idx) const
{
    Air::DeleteFacts facts;
    facts.ours = replyAuthorOf(chatLog.at(idx)).self;
    return facts;
}

void GenericChatForm::deleteEntries(const std::vector<ChatLogIdx>& entries, bool everyone)
{
    std::ignore = everyone;
    chatWidget->clearSelection();
    for (const ChatLogIdx idx : entries) {
        // The entry being edited goes, and the edit with it.
        if (isEditing() && editedEntry() == idx) {
            endEdit();
        }
        chatLog.deleteEntry(idx);
    }
}

QString GenericChatForm::deleteNotice() const
{
    return QString();
}

QString GenericChatForm::menuFooter(ChatLogIdx idx, QString* iconName) const
{
    std::ignore = idx;
    std::ignore = iconName;
    return QString();
}

void GenericChatForm::showMessageMenu(ChatLogIdx idx, const QPoint& globalPos, const QString& link)
{
    menuEntry = idx;
    const ChatLogItem& item = chatLog.at(idx);
    Air::MessageFacts facts = messageFacts(idx);
    facts.canReport = canReportEntry(idx);
    auto* const popup = new AirMessagePopup(this);
    if (canReactTo(idx)) {
        popup->setReactions(Air::quickReactions(), ownReactionOn(item),
                            [this, idx](const QString& emoji) { reactTo(idx, emoji); });
    }
    using MenuAction = AirMessagePopup::Action;
    const QString arrow = QStringLiteral("arrow-up");
    QVector<MenuAction> actions;
    for (const Air::MessageAction action : Air::messageActions(facts)) {
        switch (action) {
        case Air::MessageAction::Reply:
            actions.append({arrow, -90, AirStrings::text(AirText::MessageReply), false, false,
                            [this, idx] {
                                menuEntry = idx;
                                replyToMenuEntry();
                            }});
            break;
        case Air::MessageAction::Edit:
            actions.append({QStringLiteral("edit"), 0, AirStrings::text(AirText::MessageEdit), false,
                            false, [this, idx] { startEdit(idx); }});
            break;
        case Air::MessageAction::Pin:
        case Air::MessageAction::Unpin:
            actions.append({QStringLiteral("pin"), 0,
                            AirStrings::text(action == Air::MessageAction::Pin ? AirText::MessagePin
                                                                               : AirText::MessageUnpin),
                            false, false, [this, idx] { togglePin(idx); }});
            break;
        case Air::MessageAction::CopyText:
            actions.append({QStringLiteral("copy"), 0, AirStrings::text(AirText::MessageCopyText),
                            false, false, [this, idx] { copyEntryText(idx); }});
            break;
        case Air::MessageAction::CopyPhoto:
            actions.append({QStringLiteral("copy"), 0, AirStrings::text(AirText::MessageCopyPhoto),
                            false, false, [this, idx] { copyEntryPhoto(idx); }});
            break;
        case Air::MessageAction::Translate:
            // Never offered here: canTranslate stays false on the desktop.
            break;
        case Air::MessageAction::Forward:
            actions.append({arrow, 90, AirStrings::text(AirText::MessageForward), false, false,
                            [this, idx] { forwardEntries({idx}); }});
            break;
        case Air::MessageAction::Delete:
            actions.append({QStringLiteral("trash"), 0, AirStrings::text(AirText::MessageDelete), true,
                            false, [this, idx] { askToDeleteEntries({idx}); }});
            break;
        case Air::MessageAction::Report:
            actions.append({QStringLiteral("alert"), 0, AirStrings::text(AirText::MessageReport),
                            false, false, [this, idx] { reportEntry(idx); }});
            break;
        case Air::MessageAction::Select:
            actions.append({QStringLiteral("check"), 0, AirStrings::text(AirText::MessageSelect),
                            false, false, [this, idx] { selection->start(idx); }});
            break;
        }
    }
    // Quote and Copy link address, when they apply, stand apart under the actions.
    bool apart = true;
    if (!chatWidget->getSelectedText().isEmpty()) {
        actions.append({arrow, -90, quoteAction->text(), false, apart, [this] { quoteSelectedText(); }});
        apart = false;
    }
    if (!link.isEmpty()) {
        actions.append({QStringLiteral("copy"), 0, copyLinkAction->text(), false, apart,
                        [this] { copyLink(); }});
    }
    popup->setActions(actions);
    QString footerIcon;
    const QString footer = menuFooter(idx, &footerIcon);
    popup->setFooter(footerIcon, footer);
    popup->popup(globalPos);
}

void GenericChatForm::copyEntryText(ChatLogIdx idx)
{
    // A part of the words chosen in the transcript is what goes, as before the menu.
    if (!chatWidget->getSelectedText().isEmpty()) {
        chatWidget->copySelectedText();
        return;
    }
    if (!opensMessageMenu(idx)
        || chatLog.at(idx).getContentType() != ChatLogItem::ContentType::message) {
        return;
    }
    QGuiApplication::clipboard()->setText(
        AirStrings::transcriptWords(chatLog.at(idx).getContentAsMessage().message.content));
}

void GenericChatForm::copyEntryPhoto(ChatLogIdx idx)
{
    if (!opensMessageMenu(idx)
        || chatLog.at(idx).getContentType() != ChatLogItem::ContentType::fileTransfer) {
        return;
    }
    const ToxFile& file = chatLog.at(idx).getContentAsFile().file;
    const QImage image(file.filePath);
    if (!fileIsHere(file) || image.isNull()) {
        return;
    }
    QGuiApplication::clipboard()->setImage(image);
}

void GenericChatForm::togglePin(ChatLogIdx idx)
{
    if (!pinStore || !opensMessageMenu(idx)) {
        return;
    }
    if (isPinnedEntry(idx)) {
        unpinMessage();
        return;
    }
    const ChatLogItem& item = chatLog.at(idx);
    pinStore->pinMessage(pinChatId, Air::PinnedMessage{item.getTimestamp().toMSecsSinceEpoch(),
                                                       item.getSender().toString()});
    refreshPinnedBar();
}

void GenericChatForm::unpinMessage()
{
    if (pinStore) {
        pinStore->unpinMessage(pinChatId);
    }
    refreshPinnedBar();
}

bool GenericChatForm::isPinnedEntry(ChatLogIdx idx) const
{
    if (!pinShown) {
        return false;
    }
    if (pinnedPlace.row < 0) {
        return pinnedPlace.idx == idx;
    }
    // The bar found it among the entries not loaded; the menu opens on one loaded, maybe since.
    Air::PinnedFound found;
    return pinStore && Air::findPinned(chatLog, pinStore->pinnedMessage(pinChatId), &found)
           && found.place.row < 0 && found.place.idx == idx;
}

void GenericChatForm::refreshPinnedBar()
{
    pinShown = false;
    if (pinStore) {
        const Air::PinnedMessage pin = pinStore->pinnedMessage(pinChatId);
        Air::PinnedFound found;
        if (pin.isPinned() && Air::findPinned(chatLog, pin, &found)) {
            pinShown = true;
            pinnedPlace = found.place;
            pinnedBar->setPreview(previewOf(found));
        } else if (pin.isPinned()) {
            // The message is gone, deleted here or by its author: its pin goes with it.
            pinStore->unpinMessage(pinChatId);
        }
    }
    pinnedBar->setVisible(pinShown);
}

void GenericChatForm::forwardEntries(const std::vector<ChatLogIdx>& entries)
{
    QVector<Air::ForwardItem> items;
    bool withFiles = false;
    for (const ChatLogIdx idx : entries) {
        if (!opensMessageMenu(idx)) {
            continue;
        }
        const ChatLogItem& item = chatLog.at(idx);
        const ReplyAuthor author = replyAuthorOf(item);
        // iOS names the author so (MessageForwarder.forwardSourceName): "You" for ours, "Unknown"
        // for an author nobody confirmed.
        const QString name = author.self                ? AirStrings::text(AirText::ForwardSelf)
                             : item.isAuthorUnconfirmed() ? AirStrings::text(AirText::ReplyUnknownSender)
                                                          : AirStrings::replyName(author.name);
        Air::ForwardItem forwarded;
        forwarded.header = AirStrings::text(AirText::ForwardedFrom).arg(name);
        if (item.getContentType() == ChatLogItem::ContentType::fileTransfer) {
            const ToxFile& file = item.getContentAsFile().file;
            if (!fileIsHere(file)) {
                continue;
            }
            forwarded.filePath = file.filePath;
            withFiles = true;
        } else {
            forwarded.body = AirStrings::quotedWords(item.getContentAsMessage().message.content);
        }
        items.append(forwarded);
    }
    if (items.isEmpty()) {
        return;
    }
    selection->end();
    emit forwardRequested(items, withFiles);
}

void GenericChatForm::askToDeleteEntries(const std::vector<ChatLogIdx>& entries)
{
    QVector<Air::DeleteFacts> facts;
    std::vector<ChatLogIdx> chosen;
    for (const ChatLogIdx idx : entries) {
        if (opensMessageMenu(idx)) {
            facts.append(deleteFacts(idx));
            chosen.push_back(idx);
        }
    }
    if (chosen.empty()) {
        return;
    }
    const QString title =
        chosen.size() == 1
            ? AirStrings::text(AirText::NoteDeleteTitle)
            : AirStrings::text(AirText::MessagesDeleteTitle, static_cast<int>(chosen.size()));
    const auto remove = [this, chosen](bool everyone) {
        // The pin of a message deleted goes with it, before a message of its author sent within
        // pinnedNearMs of it could take its place (findPinned).
        if (std::any_of(chosen.begin(), chosen.end(),
                        [this](ChatLogIdx idx) { return isPinnedEntry(idx); })) {
            unpinMessage();
        }
        deleteEntries(chosen, everyone);
        selection->end();
    };
    if (Air::deleteReach(facts) == Air::DeleteReach::ForEveryone) {
        AirDialog* const dialog =
            AirDialog::confirm(this, title, deleteNotice(),
                               AirStrings::text(AirText::MessageDeleteForEveryone),
                               AirDialog::Verb::Danger, [remove] { remove(true); });
        dialog->addChoice(AirStrings::text(AirText::MessageDeleteForMe), [remove] { remove(false); });
        return;
    }
    AirDialog::confirm(this, title, deleteNotice(), AirStrings::text(AirText::MessageDeleteForMe),
                       AirDialog::Verb::Danger, [remove] { remove(false); });
}

void GenericChatForm::refreshSelection()
{
    const bool active = selection->isActive();
    selectionGutter->setVisible(active);
    selectionBar->setVisible(active);
    composer->setVisible(!active);
    selectionEscape->setEnabled(active);
    if (!active) {
        selectionGutter->setEntries({});
        msgEdit->setFocus();
        return;
    }
    QVector<Air::MessageFacts> facts;
    for (const ChatLogIdx idx : selection->inOrder()) {
        facts.append(messageFacts(idx));
    }
    selectionBar->setChoice(selection->count(), ChatSelection::offerFor(facts));
    placeSelectionMarks();
    chatWidget->setFocus(Qt::OtherFocusReason);
}

void GenericChatForm::placeSelectionMarks()
{
    if (!selection || !selection->isActive()) {
        return;
    }
    // The gutter stands beside the transcript: a row of the view is as high in it.
    const int shift = chatWidget->viewport()->mapTo(this, QPoint()).y()
                      - selectionGutter->mapTo(this, QPoint()).y();
    QVector<AirSelectionGutter::Shown> shown;
    for (const auto& entry : chatWidget->shownEntries()) {
        if (!opensMessageMenu(entry.first)) {
            continue;
        }
        AirSelectionGutter::Shown mark;
        mark.idx = entry.first;
        mark.top = entry.second.top() + shift;
        mark.bottom = entry.second.bottom() + shift;
        shown.append(mark);
    }
    selectionGutter->setEntries(shown);
}
