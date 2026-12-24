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
#include "src/chatlog/content/airalbumgrid.h"
#include "src/core/core.h"
#include "src/model/air/airalbum.h"
#include "src/model/air/airfileline.h"
#include "src/model/air/airconversation.h"
#include "src/model/air/airfilesteps.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airmessagelinks.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airmessagemenu.h"
#include "src/model/imessagedispatcher.h"
#include "src/model/names/namerules.h"
#include "src/persistence/emojirules.h"
#include "src/persistence/settings.h"
#include "src/widget/air/aircomposer.h"
#include "src/widget/air/airlocal.h"
#include "src/widget/air/airmessagepopup.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airpinnedbar.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/tool/chatquotepreview.h"
#include "src/widget/tool/chattextedit.h"
#include "src/widget/translator.h"

#include <QClipboard>
#include <QDebug>
#include <QDir>
#include <QFile>
#include <QFileDialog>
#include <QFileInfo>
#include <QGuiApplication>
#include <QHBoxLayout>
#include <QImage>
#include <QMouseEvent>
#include <QPointer>
#include <QScrollBar>
#include <QShortcut>
#include <QStandardPaths>
#include <QVBoxLayout>
#include <QtConcurrent/QtConcurrentRun>

#include <algorithm>
#include <functional>
#include <memory>
#include <set>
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

/**
 * A file of the transcript whose bytes are all on this device. KHANDAQ (parity MSG-29,
 * docs/MESSAGE-MENU.md 1, "Here"): one of ours unless deleted from the disk, while it still goes
 * too; one of theirs once it came whole.
 */
bool fileIsHere(const ToxFile& file)
{
    const bool whole = file.direction == ToxFile::SENDING || file.status == ToxFile::FINISHED;
    return whole && !file.filePath.isEmpty() && QFileInfo(file.filePath).isFile();
}

/** KHANDAQ (parity MSG-30): the colour of the mark of the log that starts the line under a menu. */
AirTokens::Color markInk(Air::EntryStatus mark)
{
    switch (mark) {
    case Air::EntryStatus::Transit:
        return AirTokens::Color::Transit;
    case Air::EntryStatus::Seen:
        return AirTokens::Color::MarkSeen;
    case Air::EntryStatus::None:
    case Air::EntryStatus::Sending:
    case Air::EntryStatus::Sent:
    case Air::EntryStatus::Delivered:
    case Air::EntryStatus::Failed:
        break;
    }
    return AirTokens::Color::Ink3;
}

/**
 * What the pinned bar says of its entry: the start of its words, or what kind of file it is; a
 * picture with a caption, the start of its caption (inbox #153, design/DESIGN.md "Pinned messages").
 */
QString previewOf(const Air::PinnedFound& found)
{
    if (!found.caption.isEmpty()) {
        return AirStrings::messageWords(found.caption);
    }
    return found.file ? AirStrings::fileWords(found.content)
                      : AirStrings::messageWords(found.content);
}

/**
 * KHANDAQ (inbox #110): the bar shows the pin of pins whose message was found as found, its number
 * and how many there are; none hides it.
 */
void presentPin(AirPinnedBar& bar, const Air::ChatPins& pins, const Air::PinnedFound* found)
{
    if (found) {
        bar.setPreview(previewOf(*found));
        bar.setNumbers(pins.shownNumber(), pins.count());
    }
    bar.setVisible(found != nullptr);
}

/** Reply and the reactions of an album go on its item 0, as a reply to a photo does (section 5.1, 5.4). */
ChatLogIdx firstOfAlbum(const Air::Album::Grid& album)
{
    return ChatLogIdx(static_cast<size_t>(
        !album.items.isEmpty() && album.items.at(0) >= 0 ? album.items.at(0) : album.anchor));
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
    transcriptColumn = new QVBoxLayout();
    transcriptColumn->setContentsMargins(0, 0, 0, 0);
    transcriptColumn->setSpacing(0);
    transcriptColumn->addWidget(pinnedBar);
    transcriptColumn->addLayout(transcriptRow, 1);
    contentLayout->insertLayout(at, transcriptColumn, 1);
    contentLayout->insertWidget(contentLayout->indexOf(composer), selectionBar);

    connect(pinnedBar, &QAbstractButton::clicked, this, &GenericChatForm::showPinnedEntry);
    connect(pinnedBar, &AirPinnedBar::unpinRequested, this, &GenericChatForm::unpinShownMessage);
    connect(&chatLog, &IChatLog::itemUpdated, this, [this](ChatLogIdx idx) {
        // A message deleted leaves the choice, and its pin goes; an edit of the one the bar shows
        // shows in the bar.
        if (selection->contains(idx) && !chatLog.isShown(idx)) {
            selection->forget(idx);
        }
        for (int i = 0; i < pinsFound.size(); ++i) {
            const IChatLog::DatedPlace& place = pinsFound.at(i).place;
            if (place.row >= 0 || place.idx != idx) {
                continue;
            }
            if (!chatLog.isShown(idx)) {
                refreshPinnedBar();
            } else if (i == pins.shownNumber() - 1) {
                showPinned();
            }
            break;
        }
    });
    // Its author may delete a message the conversation has not loaded.
    connect(&chatLog, &IChatLog::targetDeleted, this, [this] {
        if (!pins.isEmpty()) {
            refreshPinnedBar();
        }
    });
    connect(&chatLog, &IChatLog::cleared, this, &GenericChatForm::historyCleared);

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
            // KHANDAQ (parity MSG-29): a picture with a caption, or an album, gives its words.
            ChatLogIdx wordsIdx{0};
            if (wordsEntryOf(idx, &wordsIdx)) {
                words.append(AirStrings::transcriptWords(
                    chatLog.at(wordsIdx).getContentAsMessage().message.content));
            }
        }
        // KHANDAQ (task 27): without the removed emoji.
        QGuiApplication::clipboard()->setText(EmojiRules::typed(ChatSelection::copiedText(words)));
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
                    || !chatWidget->entryAtGlobalPos(mouse->globalPos(), idx)) {
                    return false;
                }
                // KHANDAQ (MSG-09, docs/MESSAGE-MENU.md 2.2): the words under a picture are one
                // message with it: a click on them chooses the picture.
                ChatLogIdx captioned{0};
                if (chatWidget->captionedFileOf(idx, &captioned)) {
                    idx = captioned;
                }
                if (!opensMessageMenu(idx)) {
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

    // KHANDAQ (MSG-45, docs/QUICK-REACTION.md): a double click on a message reacts where the bar
    // of its menu does.
    chatWidget->setQuickReaction([this](ChatLogIdx idx) { return quickReact(idx); });
}

Air::QuickReaction::Line GenericChatForm::reactionLineOf(ChatLogIdx idx,
                                                          Air::QuickReaction::Line::Chat chat) const
{
    using Line = Air::QuickReaction::Line;
    Line line;
    line.chat = chat;
    // A call line is a system message here, as every line nobody wrote.
    line.kind = Line::Kind::Service;
    if (idx >= chatLog.getFirstIdx() && idx < chatLog.getNextIdx() && chatLog.isShown(idx)) {
        const ChatLogItem::ContentType type = chatLog.at(idx).getContentType();
        if (type == ChatLogItem::ContentType::message
            || type == ChatLogItem::ContentType::fileTransfer) {
            line.kind = Line::Kind::Message;
        }
    }
    line.choosing = selection != nullptr && selection->isActive();
    return line;
}

ChatLogIdx GenericChatForm::reactionEntryOf(ChatLogIdx idx) const
{
    // As showMessageMenu goes: an album's menu first, then the picture of the words under it.
    if (const Air::Album::Grid* const album = chatWidget->albumOf(idx)) {
        return firstOfAlbum(*album);
    }
    ChatLogIdx captioned{0};
    if (chatWidget->captionedFileOf(idx, &captioned)) {
        return reactionEntryOf(captioned);
    }
    return idx;
}

bool GenericChatForm::quickReact(ChatLogIdx idx)
{
    const QString emoji =
        Air::QuickReaction::value(settings.getDoubleTapReaction(), settings.getHideLivingEmoji());
    const ChatLogIdx entry = reactionEntryOf(idx);
    if (emoji.isEmpty() || !canReactTo(entry)) {
        return false;
    }
    // What a pick of it in the bar does: the same emoji again takes ours back.
    reactTo(entry, emoji);
    return true;
}

void GenericChatForm::setPinStore(AirLocal* store, const QString& chatEntryId)
{
    pinStore = store;
    pinChatId = chatEntryId;
    localStoreSet();
    // KHANDAQ (inbox #110): the bar shows the latest pin of the chat first.
    pins = Air::ChatPins();
    refreshPinnedBar();
    // KHANDAQ (inbox #123): the reading place of the chat is kept beside its pins.
    const QPointer<AirLocal> keeper(store);
    const QString chatId = chatEntryId;
    chatWidget->setPlaceKeeper(
        [keeper, chatId] { return keeper ? keeper->resumePlace(chatId) : Air::Resume::Place(); },
        [keeper, chatId](const Air::Resume::Place& place) {
            if (keeper) {
                keeper->setResumePlace(chatId, place);
            }
        });
}

bool GenericChatForm::restoreReadingPlace()
{
    return chatWidget->restoreReadingPlace();
}

GenericChatForm::ForwardTaken GenericChatForm::takeForward(const QVector<Air::ForwardPiece>& pieces)
{
    ForwardTaken taken;
    const bool withFiles =
        std::any_of(pieces.begin(), pieces.end(), [](const Air::ForwardPiece& piece) {
            return piece.kind != Air::ForwardPiece::Kind::Text;
        });
    taken.refusal = forwardRefusal(withFiles);
    if (!taken.refusal.isEmpty() || pieces.isEmpty()) {
        return taken;
    }
    // KHANDAQ (15.12.2026, DESIGN-forward-multi.md section 3): each file under the name it came
    // with (sendNameOf), never the name this device keeps it under.
    for (const Air::ForwardPiece& piece : pieces) {
        for (int i = 0; i < piece.paths.size() && i < piece.names.size(); ++i) {
            forwardNames.insert(piece.paths.at(i),
                                Air::forwardFileName(piece.names.at(i), piece.paths.at(i)));
        }
    }
    // KHANDAQ (inbox #122): each as a message of its own, through the paths of this chat, which
    // say what went (personSent) and why a file did not (sayFilesNotSent) back here.
    forwarding = true;
    forwardWent = false;
    forwardRefusals.clear();
    for (const Air::ForwardPiece& piece : pieces) {
        switch (piece.kind) {
        case Air::ForwardPiece::Kind::Text:
            // KHANDAQ (task 27): words with nothing left once the removed emoji went are not sent.
            if (EmojiRules::isBlank(piece.text)) {
                break;
            }
            messageDispatcher.sendMessage(false, piece.text);
            forwardWent = true;
            break;
        case Air::ForwardPiece::Kind::File:
            // KHANDAQ (inbox #171, DESIGN-forward-multi.md 5.1): a file with its line, which says
            // whom it came from and holds the caption of a picture.
            if (!piece.line.isEmpty()) {
                sendForwardedWithLine(piece.paths, piece.line, false);
            } else if (piece.text.trimmed().isEmpty()) {
                // KHANDAQ (inbox #153): a picture with its caption goes as this chat sends one,
                // the caption right after its file.
                sendPreparedFiles(piece.paths);
            } else {
                sendPreparedAlbum(piece.paths, piece.text, false);
            }
            break;
        case Air::ForwardPiece::Kind::Album:
            if (!piece.line.isEmpty()) {
                sendForwardedWithLine(piece.paths, piece.line, true);
            } else {
                sendPreparedAlbum(piece.paths, piece.text, true);
            }
            break;
        }
    }
    forwarding = false;
    forwardRefusals.removeDuplicates();
    taken.went = forwardWent;
    taken.refusal = forwardRefusals.join(QLatin1Char(' '));
    forwardRefusals.clear();
    return taken;
}

QString GenericChatForm::forwardRefusal(bool withFiles) const
{
    std::ignore = withFiles;
    return QString();
}

bool GenericChatForm::stillForwardable(const Air::ForwardItem& item) const
{
    for (const qint64 entry : item.entries) {
        const ChatLogIdx idx(static_cast<size_t>(entry));
        if (entry < 0 || !opensMessageMenu(idx)) {
            return false;
        }
        const ChatLogItem& logged = chatLog.at(idx);
        if (logged.getContentType() == ChatLogItem::ContentType::fileTransfer
            && !fileIsHere(logged.getContentAsFile().file)) {
            return false;
        }
    }
    return true;
}

void GenericChatForm::sayFilesNotSent(QStringList refusals)
{
    if (refusals.isEmpty()) {
        return;
    }
    refusals.removeDuplicates();
    if (forwarding) {
        forwardRefusals += refusals;
        return;
    }
    AirDialog::notice(this, AirStrings::text(AirText::FileNotSentTitle),
                      refusals.join(QLatin1Char('\n')));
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
    // KHANDAQ (parity MSG-29, docs/MESSAGE-MENU.md 2.3): an album is one message: Reply, the
    // reactions and Pin on item 0, Edit on its caption, Forward when every item is here.
    const Air::Album::Grid* const album = chatWidget->albumOf(idx);
    ChatLogIdx at = idx;
    if (album && !album->items.isEmpty() && album->items.at(0) >= 0) {
        at = ChatLogIdx(static_cast<size_t>(album->items.at(0)));
    }
    const ChatLogItem& item = chatLog.at(at);
    facts.ours = replyAuthorOf(item).self;
    facts.canReply = canReplyTo(at) || repliesElsewhere(at);
    facts.editable = editsFromMenu(at);
    facts.pinned = isPinnedEntry(at);
    // The desktop has no translator of its own (spec-wave1 B, item 5).
    facts.canTranslate = false;
    ChatLogIdx wordsIdx{0};
    if (wordsEntryOf(idx, &wordsIdx)) {
        facts.hasWords = !AirStrings::transcriptWords(
                              chatLog.at(wordsIdx).getContentAsMessage().message.content)
                              .trimmed()
                              .isEmpty();
    }
    if (album) {
        facts.kind = Air::MessageKind::Album;
        facts.here = !album->items.isEmpty();
        for (const qint64 part : album->items) {
            const ChatLogIdx partIdx(static_cast<size_t>(std::max<qint64>(part, 0)));
            facts.here = facts.here && part >= 0 && opensMessageMenu(partIdx)
                         && chatLog.at(partIdx).getContentType()
                                == ChatLogItem::ContentType::fileTransfer
                         && fileIsHere(chatLog.at(partIdx).getContentAsFile().file);
        }
        if (const AirAlbumGrid* const grid =
                chatWidget->albumGridAt(ChatLogIdx(static_cast<size_t>(album->anchor)))) {
            facts.album.showable = grid->offersShow();
            facts.album.waiting = grid->offersAccept();
            facts.album.savable = !grid->pathsHere().isEmpty();
            facts.album.failed = grid->offersSendAgain();
            facts.album.going = grid->offersCancel();
        }
    } else if (item.getContentType() == ChatLogItem::ContentType::fileTransfer) {
        const ToxFile& file = item.getContentAsFile().file;
        facts.kind = Air::fileKindOf(file.fileName) == Air::FileKind::Photo ? Air::MessageKind::Photo
                                                                             : Air::MessageKind::File;
        facts.here = fileIsHere(file);
    } else {
        facts.kind = Air::MessageKind::Text;
    }
    // KHANDAQ (task 24): a photo, a video, a file or an album of ours edits the caption under it,
    // by the rules of a text.
    ChatLogIdx caption{0};
    facts.editsCaption = facts.kind != Air::MessageKind::Text && chatWidget->captionOf(at, &caption)
                         && editsFromMenu(caption);
    return facts;
}

bool GenericChatForm::wordsEntryOf(ChatLogIdx idx, ChatLogIdx* words) const
{
    if (!opensMessageMenu(idx) && !chatWidget->albumOf(idx)) {
        return false;
    }
    if (!chatWidget->albumOf(idx)
        && chatLog.at(idx).getContentType() == ChatLogItem::ContentType::message) {
        *words = idx;
        return true;
    }
    return chatWidget->captionOf(idx, words);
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
        // KHANDAQ (parity MSG-29): what still goes stops first; a text taken back is gone with it.
        if (!stopInTransit(idx)) {
            chatLog.deleteEntry(idx);
        }
    }
}

bool GenericChatForm::stopInTransit(ChatLogIdx idx)
{
    std::ignore = idx;
    return false;
}

QString GenericChatForm::deleteNotice() const
{
    return QString();
}

Air::MessageFooter GenericChatForm::menuFooter(ChatLogIdx idx) const
{
    std::ignore = idx;
    return Air::MessageFooter();
}

qint64 GenericChatForm::menuExpires(ChatLogIdx idx) const
{
    std::ignore = idx;
    return 0;
}

void GenericChatForm::localStoreSet() {}

AirLocal* GenericChatForm::localStore() const
{
    return pinStore;
}

QString GenericChatForm::localChatId() const
{
    return pinChatId;
}

void GenericChatForm::showMenuFooter(AirMessagePopup& popup, ChatLogIdx idx) const
{
    const Air::MessageFooter footer = menuFooter(idx);
    // The day and the words in the language of the app, as the transcript says them.
    popup.setFooter(Air::statusIconName(footer.mark),
                    AirStrings::messageFooterText(footer, QDateTime::currentDateTime(),
                                                  Translator::locale()),
                    markInk(footer.mark));
    // KHANDAQ (task 31, docs/AUTO-DELETE.md section 9, rule 4): a line of its own under the line of
    // delivery, or alone, with the time left when the menu opens.
    const qint64 expires = menuExpires(idx);
    if (expires > 0) {
        popup.setExpiry(QStringLiteral("clock"),
                        AirStrings::autoDeleteRemaining(expires, QDateTime::currentMSecsSinceEpoch()));
    }
}

void GenericChatForm::showMessageMenu(ChatLogIdx idx, const QPoint& globalPos, const QString& link)
{
    // KHANDAQ (30.11.2026): an album has a menu of its own. KHANDAQ (parity MSG-29): a link
    // pressed in its caption too, which it copies.
    if (chatWidget->albumOf(idx) && chatWidget->getSelectedText().isEmpty()) {
        showAlbumMenu(idx, globalPos, link);
        return;
    }
    // KHANDAQ (parity MSG-29, docs/MESSAGE-MENU.md 2.2): the words under a picture are one message
    // with it: a click on them opens its menu.
    ChatLogIdx captioned{0};
    if (chatWidget->getSelectedText().isEmpty() && chatWidget->captionedFileOf(idx, &captioned)) {
        showMessageMenu(captioned, globalPos, link);
        return;
    }
    menuEntry = idx;
    const ChatLogItem& item = chatLog.at(idx);
    Air::MessageFacts facts = messageFacts(idx);
    facts.canReport = canReportEntry(idx);
    // KHANDAQ (task 24): the menu of a photo, a video or a file of ours edits the caption under it,
    // by the rules of a text.
    ChatLogIdx caption{0};
    const bool editsCaption = facts.editsCaption && chatWidget->captionOf(idx, &caption);
    // KHANDAQ (parity MSG-06): of the visible words, so never one of the head of a reply.
    // KHANDAQ (parity MSG-29): of a picture, those of its caption, wherever it was clicked.
    ChatLogIdx wordsIdx{0};
    QVector<Air::MessageLink> wordLinks;
    if (wordsEntryOf(idx, &wordsIdx)) {
        wordLinks = Air::messageLinks(AirStrings::transcriptWords(
            chatLog.at(wordsIdx).getContentAsMessage().message.content));
    }
    facts.link = Air::linkToCopy(wordLinks, link);
    const QString copiedLink = facts.link;
    auto* const popup = new AirMessagePopup(this);
    if (canReactTo(idx)) {
        popup->setReactions(Air::quickReactions(settings.getHideLivingEmoji()), ownReactionOn(item),
                            [this, idx](const QString& emoji) { reactTo(idx, emoji); });
        popup->setEveryReaction(everyReaction());
        popup->setEmojiPictures(reactionPictures());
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
                            false, [this, idx, caption, editsCaption] {
                                if (editsCaption) {
                                    startCaptionEdit(caption);
                                } else {
                                    startEdit(idx);
                                }
                            }});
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
                            false, false, [this, wordsIdx] { copyEntryText(wordsIdx); }});
            break;
        case Air::MessageAction::CopyLink:
            // KHANDAQ (parity MSG-06): the icon of a link, as on Android (ic_msg_action_link).
            actions.append({QStringLiteral("link"), 0, AirStrings::text(AirText::MessageCopyLink),
                            false, false, [this, copiedLink] {
                                QGuiApplication::clipboard()->setText(copiedLink);
                                AirToast::post(this, AirStrings::text(AirText::YouLinkCopied));
                            }});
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
        case Air::MessageAction::CopyCaption:
        case Air::MessageAction::DownloadAll:
        case Air::MessageAction::ShowAll:
        case Air::MessageAction::SaveAll:
        case Air::MessageAction::SendAgain:
        case Air::MessageAction::CancelSending:
            // An album's own (showAlbumMenu).
            break;
        }
    }
    // Quote and Copy link address, when they apply, stand apart under the actions; the address of
    // a link that is not of the words, as they have Copy Link.
    bool apart = true;
    if (!chatWidget->getSelectedText().isEmpty()) {
        actions.append({arrow, -90, quoteAction->text(), false, apart, [this] { quoteSelectedText(); }});
        apart = false;
    }
    if (!link.isEmpty() && !Air::pressedLink(wordLinks, link)) {
        actions.append({QStringLiteral("link"), 0, copyLinkAction->text(), false, apart,
                        [this] { copyLink(); }});
    }
    popup->setActions(actions);
    showMenuFooter(*popup, idx);
    popup->popup(globalPos);
    // KHANDAQ (01.12.2026, inbox #102): the message stands in the selected tint until it closes.
    chatWidget->tintForMenu(idx, popup);
}

void GenericChatForm::copyEntryText(ChatLogIdx idx)
{
    // A part of the words chosen in the transcript is what goes, as before the menu.
    if (!chatWidget->getSelectedText().isEmpty()) {
        chatWidget->copySelectedText();
        return;
    }
    // KHANDAQ (parity MSG-29): the caption of a picture is not shown as an entry of its own.
    if (idx < chatLog.getFirstIdx() || idx >= chatLog.getNextIdx()
        || chatLog.at(idx).getContentType() != ChatLogItem::ContentType::message) {
        return;
    }
    // KHANDAQ (task 27, docs/DESIGN-emoji.md): without the removed emoji: Khandaq never hands one on.
    QGuiApplication::clipboard()->setText(EmojiRules::typed(
        AirStrings::transcriptWords(chatLog.at(idx).getContentAsMessage().message.content)));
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
    // KHANDAQ (inbox #110): Unpin takes only the pin of this message away; Pin adds it after the
    // others, and the bar shows it.
    const Air::PinnedMessage pinned = pinOfEntry(idx);
    const ChatLogItem& item = chatLog.at(idx);
    const bool changed =
        pinned.isPinned() ? pins.unpin(pinned)
                          : pins.pin(Air::PinnedMessage{item.getTimestamp().toMSecsSinceEpoch(),
                                                        item.getSender().toString()});
    if (changed) {
        savePins();
    }
    refreshPinnedBar();
}

void GenericChatForm::showPinnedEntry()
{
    // The bar moves on to the pin before the one it showed, and after the earliest to the latest.
    const Air::PinnedMessage pin = pins.tap();
    Air::PinnedFound found;
    if (pin.isPinned() && Air::findPinned(chatLog, pin, &found)) {
        // The message is shown where it stands, loaded when it is not (ChatWidget::showEntry).
        chatWidget->showEntry(chatLog.idxOf(found.place));
        showPinned();
    } else {
        // It is gone: its pin goes with it.
        refreshPinnedBar();
    }
}

void GenericChatForm::unpinShownMessage()
{
    // The bar shows the pin before it then, the latest when it was the earliest.
    if (pins.unpinShown()) {
        savePins();
    }
    refreshPinnedBar();
}

void GenericChatForm::savePins()
{
    if (pinStore) {
        pinStore->setPinnedMessages(pinChatId, pins.list());
    }
}

Air::PinnedMessage GenericChatForm::pinOfEntry(ChatLogIdx idx) const
{
    if (pins.isEmpty()) {
        return Air::PinnedMessage();
    }
    const ChatLogItem& item = chatLog.at(idx);
    const qint64 timeMs = item.getTimestamp().toMSecsSinceEpoch();
    const QString author = item.getSender().toString().toUpper();
    const QVector<Air::PinnedMessage> kept = pins.list();
    for (const Air::PinnedMessage& pin : kept) {
        // Only a pin of its author dated within pinnedNearMs of it may name it, and only when it is
        // the nearest of theirs (findPinned): the menu opens on an entry the log holds, which
        // findPinned gives by its index.
        if (pin.authorKey != author || qAbs(pin.timeMs - timeMs) > Air::pinnedNearMs) {
            continue;
        }
        Air::PinnedFound found;
        if (Air::findPinned(chatLog, pin, &found) && found.place.row < 0
            && found.place.idx == idx) {
            return pin;
        }
    }
    return Air::PinnedMessage();
}

bool GenericChatForm::isPinnedEntry(ChatLogIdx idx) const
{
    return pinOfEntry(idx).isPinned();
}

void GenericChatForm::historyCleared()
{
    // What was being done to an entry that went ends with it; what was written stays in the field.
    selection->end();
    endEdit();
    if (quotePreview->hasQuote()) {
        quotePreview->clearQuote();
    }
    chatWidget->clear();
    refreshPinnedBar();
}

void GenericChatForm::noteCaption(Air::PinnedFound& found) const
{
    // KHANDAQ (inbox #153): a picture the log holds, by the caption shown under it.
    if (found.file && found.place.row < 0) {
        found.caption = chatWidget->captionWordsByRule(found.place.idx);
    }
}

void GenericChatForm::refreshPinnedBar()
{
    if (pinStore) {
        pins.take(pinStore->pinnedMessages(pinChatId));
    } else {
        pins = Air::ChatPins();
    }
    // A message gone, deleted here or by its author, takes its pin with it, and the count follows.
    pinsFound.clear();
    bool gone = false;
    const QVector<Air::PinnedMessage> kept = pins.list();
    for (const Air::PinnedMessage& pin : kept) {
        Air::PinnedFound found;
        if (Air::findPinned(chatLog, pin, &found)) {
            noteCaption(found);
            pinsFound.append(found);
        } else {
            pins.unpin(pin);
            gone = true;
        }
    }
    if (gone) {
        savePins();
    }
    // What is left are the pins found, in their order.
    const int shownAt = pins.shownNumber() - 1;
    presentPin(*pinnedBar, pins, shownAt < 0 ? nullptr : &pinsFound.at(shownAt));
}

void GenericChatForm::showPinned()
{
    const Air::PinnedMessage pin = pins.shown();
    Air::PinnedFound found;
    if (pin.isPinned() && Air::findPinned(chatLog, pin, &found)) {
        noteCaption(found);
        presentPin(*pinnedBar, pins, &found);
    } else {
        refreshPinnedBar();
    }
}

void GenericChatForm::forwardEntries(const std::vector<ChatLogIdx>& chosen)
{
    // KHANDAQ (02.12.2026, inbox #113): what a forward needs to know of the row
    // (Air::writeForward): the name its author gave themselves, never an alias nor our word for
    // us; whose a row nobody confirmed is, nobody knows (K-01); every note is ours.
    const auto rowOf = [this](const ChatLogItem& item) {
        const ReplyAuthor author = replyAuthorOf(item);
        Air::ForwardRow row;
        row.from = forwardsFrom();
        row.confirmed = !item.isAuthorUnconfirmed();
        row.ours = row.from == Air::ForwardWhere::Saved || (author.self && row.confirmed);
        row.ownName = author.name;
        row.authorLabel =
            author.key.isEmpty()
                ? QString()
                : Names::fallbackLabel(author.key.toString(), row.from == Air::ForwardWhere::Group
                                                                  ? Names::Role::Member
                                                                  : Names::Role::Contact);
        row.groupTitle = forwardGroupTitle();
        return row;
    };
    const auto isFile = [this](ChatLogIdx idx) {
        return chatLog.at(idx).getContentType() == ChatLogItem::ContentType::fileTransfer;
    };
    // KHANDAQ (inbox #122): Forward is offered for what is whole on this device; a file still on
    // its way says so, and nothing goes (DESIGN-forward-multi.md section 3).
    const auto filesAway = [this] {
        AirToast::post(this, AirStrings::text(AirText::ForwardFilesAway));
    };
    QVector<Air::ForwardItem> items;
    std::set<ChatLogIdx> taken;
    bool withFiles = false;
    bool privateHere = false;
    for (const ChatLogIdx idx : chosen) {
        if (taken.count(idx) > 0) {
            continue;
        }
        // KHANDAQ (inbox #122): an album goes on as one album with its caption, under a new id
        // (DESIGN-media-albums.md), not as its files one by one.
        if (const Air::Album::Grid* const album = chatWidget->albumOf(idx)) {
            const Air::Album::Grid grid = *album;
            Air::ForwardItem forwarded;
            for (const qint64 item : grid.items) {
                const ChatLogIdx part(static_cast<size_t>(std::max<qint64>(item, 0)));
                if (item < 0 || !opensMessageMenu(part) || !isFile(part)
                    || !fileIsHere(chatLog.at(part).getContentAsFile().file)) {
                    filesAway();
                    return;
                }
                forwarded.albumPaths.append(chatLog.at(part).getContentAsFile().file.filePath);
                forwarded.entries.append(item);
                taken.insert(part);
            }
            for (const qint64 copy : grid.copies) {
                taken.insert(ChatLogIdx(static_cast<size_t>(copy)));
            }
            if (forwarded.albumPaths.isEmpty()) {
                continue;
            }
            const ChatLogIdx first(static_cast<size_t>(grid.items.first()));
            forwarded.row = rowOf(chatLog.at(first));
            forwarded.row.text = chatWidget->captionWords(first);
            if (grid.caption >= 0) {
                const ChatLogIdx caption(static_cast<size_t>(grid.caption));
                taken.insert(caption);
                forwarded.entries.append(grid.caption);
                // KHANDAQ (15.12.2026, inbox #171): a forwarded album's caption is its line.
                if (Air::FileLine::readTag(chatLog.at(first).getContentAsFile().file.resumeFileId)
                        .forwarded
                    && chatLog.at(caption).getContentType() == ChatLogItem::ContentType::message) {
                    forwarded.line = AirStrings::transcriptWords(
                        chatLog.at(caption).getContentAsMessage().message.content);
                }
            }
            withFiles = true;
            privateHere = privateHere || repliesElsewhere(first);
            items.append(forwarded);
            continue;
        }
        taken.insert(idx);
        if (!opensMessageMenu(idx)) {
            continue;
        }
        const ChatLogItem& item = chatLog.at(idx);
        Air::ForwardItem forwarded;
        forwarded.row = rowOf(item);
        forwarded.entries.append(static_cast<qint64>(idx.get()));
        if (isFile(idx)) {
            const ToxFile& file = item.getContentAsFile().file;
            if (!fileIsHere(file)) {
                filesAway();
                return;
            }
            forwarded.filePath = file.filePath;
            forwarded.fileName = file.fileName;
            withFiles = true;
            // KHANDAQ (inbox #153, DESIGN-forward-multi.md section 5): a photo or a video goes with
            // the caption the transcript shows under it, right after it as this chat sends a
            // caption, and that caption never goes apart.
            ChatLogIdx caption{0};
            if (chatWidget->captionOf(idx, &caption)) {
                forwarded.row.text = chatWidget->captionWords(idx);
                forwarded.entries.append(static_cast<qint64>(caption.get()));
                taken.insert(caption);
            }
            // KHANDAQ (15.12.2026, inbox #171, DESIGN-forward-multi.md 5.1): the line it came
            // with, which the header of the forward is written from; never a text of its own.
            ChatLogIdx line{0};
            if (chatWidget->fileLineOf(idx, &line)) {
                forwarded.line = AirStrings::transcriptWords(
                    chatLog.at(line).getContentAsMessage().message.content);
                if (taken.count(line) == 0) {
                    forwarded.entries.append(static_cast<qint64>(line.get()));
                    taken.insert(line);
                }
            }
        } else {
            // KHANDAQ (task 27, docs/DESIGN-emoji.md): without the removed emoji.
            forwarded.row.text =
                EmojiRules::typed(AirStrings::quotedWords(item.getContentAsMessage().message.content));
        }
        privateHere = privateHere || repliesElsewhere(idx);
        items.append(forwarded);
    }
    if (items.isEmpty()) {
        return;
    }
    // KHANDAQ (inbox #168, DESIGN-forward-multi.md 9): Select stays while the picker is open; Send
    // ends it (forwardSent), Cancel and Esc give the choice back as it was.
    emit forwardRequested(items, withFiles, privateHere ? pinChatId : QString());
}

void GenericChatForm::forwardSent()
{
    if (selection->isActive()) {
        selection->end();
    }
}

void GenericChatForm::askToDeleteEntries(const std::vector<ChatLogIdx>& entries)
{
    QVector<Air::DeleteFacts> facts;
    std::vector<ChatLogIdx> chosen;
    // KHANDAQ (30.11.2026): an album counts as one message, and its items, their copies and its
    // caption all go (DESIGN-media-albums.md 5.3). KHANDAQ (inbox #146, MESSAGE-MENU.md 2.2): a
    // photo or a video with the caption drawn under it, from the menu and from Select alike.
    int shown = 0;
    for (const ChatLogIdx idx : entries) {
        if (!opensMessageMenu(idx)) {
            continue;
        }
        ++shown;
        std::vector<ChatLogIdx> parts = albumEntries(idx, true);
        ChatLogIdx caption{0};
        if (!chatWidget->albumOf(idx) && chatWidget->captionOf(idx, &caption)) {
            parts.push_back(caption);
        }
        // KHANDAQ (15.12.2026, inbox #171): and the line of a forwarded file, which it draws.
        ChatLogIdx line{0};
        if (chatWidget->fileLineOf(idx, &line)
            && std::find(parts.begin(), parts.end(), line) == parts.end()) {
            parts.push_back(line);
        }
        for (const ChatLogIdx part : parts) {
            if (opensMessageMenu(part)
                && std::find(chosen.begin(), chosen.end(), part) == chosen.end()) {
                facts.append(deleteFacts(part));
                chosen.push_back(part);
            }
        }
    }
    if (chosen.empty()) {
        return;
    }
    const QString title = shown == 1
                              ? AirStrings::text(AirText::NoteDeleteTitle)
                              : AirStrings::text(AirText::MessagesDeleteTitle, shown);
    const auto remove = [this, chosen](bool everyone) {
        // The pin of a message deleted goes with it, before a message of its author sent within
        // pinnedNearMs of it could take its place (findPinned). KHANDAQ (inbox #110): only the
        // pins of the messages deleted, and the bar keeps the pin it showed when it stays.
        bool unpinned = false;
        for (const ChatLogIdx idx : chosen) {
            if (!opensMessageMenu(idx)) {
                continue;
            }
            const Air::PinnedMessage pin = pinOfEntry(idx);
            unpinned = (pin.isPinned() && pins.unpin(pin)) || unpinned;
        }
        if (unpinned) {
            savePins();
            refreshPinnedBar();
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
    // KHANDAQ (01.12.2026, #102): the bubbles of the chosen ones, and the rows a click chooses by.
    chatWidget->showChoice(active, selection->inOrder());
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
        // KHANDAQ (MSG-09): the words under a picture take no mark of their own: the mark of the
        // picture stands for the two, and a press beside the words chooses it.
        ChatLogIdx captioned{0};
        if (chatWidget->captionedFileOf(entry.first, &captioned)) {
            if (!shown.isEmpty() && shown.last().idx == captioned) {
                shown.last().bottom = entry.second.bottom() + shift;
            } else if (opensMessageMenu(captioned)) {
                // The picture is above the view: the mark beside its words stands for it.
                AirSelectionGutter::Shown mark;
                mark.idx = captioned;
                mark.top = entry.second.top() + shift;
                mark.bottom = entry.second.bottom() + shift;
                shown.append(mark);
            }
            continue;
        }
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

// ---- KHANDAQ (30.11.2026): albums of photos and videos (DESIGN-media-albums.md) ----

std::vector<ChatLogIdx> GenericChatForm::albumEntries(ChatLogIdx idx, bool withCopies) const
{
    const Air::Album::Grid* const album = chatWidget->albumOf(idx);
    if (!album) {
        return {idx};
    }
    std::vector<ChatLogIdx> parts;
    for (const qint64 item : album->items) {
        if (item >= 0) {
            parts.emplace_back(static_cast<size_t>(item));
        }
    }
    if (withCopies) {
        for (const qint64 copy : album->copies) {
            parts.emplace_back(static_cast<size_t>(copy));
        }
    }
    if (album->caption >= 0) {
        parts.emplace_back(static_cast<size_t>(album->caption));
    }
    return parts;
}

void GenericChatForm::showAlbumMenu(ChatLogIdx idx, const QPoint& globalPos, const QString& link)
{
    const Air::Album::Grid* const shownAlbum = chatWidget->albumOf(idx);
    if (!shownAlbum) {
        return;
    }
    // A copy: the assembly may change while the menu is open.
    const Air::Album::Grid album = *shownAlbum;
    const ChatLogIdx anchor(static_cast<size_t>(album.anchor));
    const ChatLogIdx first = firstOfAlbum(album);
    menuEntry = first;
    const QString caption = chatWidget->captionWords(first);
    const QString quoted = caption.trimmed().isEmpty()
                               ? AirStrings::albumText(album.shape.count, album.shape.videos)
                               : caption;
    // KHANDAQ (task 25, batch 0, decision 5): what the reply carries, in words every client reads.
    const QString carried = caption.trimmed().isEmpty()
                                ? AirStrings::wireAlbumText(album.shape.count, album.shape.videos)
                                : caption;
    AirAlbumGrid* const grid = chatWidget->albumGridAt(anchor);
    const QStringList here = grid ? grid->pathsHere() : QStringList();

    auto* const popup = new AirMessagePopup(this);
    if (canReactTo(first)) {
        popup->setReactions(Air::quickReactions(settings.getHideLivingEmoji()),
                            ownReactionOn(chatLog.at(first)),
                            [this, first](const QString& emoji) { reactTo(first, emoji); });
        popup->setEveryReaction(everyReaction());
        popup->setEmojiPictures(reactionPictures());
    }
    using MenuAction = AirMessagePopup::Action;
    const QString arrow = QStringLiteral("arrow-up");
    QVector<MenuAction> actions;
    // KHANDAQ (parity MSG-29, docs/MESSAGE-MENU.md 2.3): the facts of the album as one message.
    Air::MessageFacts facts = messageFacts(anchor);
    facts.canReport = canReportEntry(first);
    // KHANDAQ (task 24): an album of ours edits its caption, the album's one (section 2.3).
    ChatLogIdx captionIdx{0};
    const bool hasCaption = chatWidget->captionOf(first, &captionIdx);
    QVector<Air::MessageLink> wordLinks;
    if (hasCaption) {
        wordLinks = Air::messageLinks(AirStrings::transcriptWords(
            chatLog.at(captionIdx).getContentAsMessage().message.content));
    }
    facts.link = Air::linkToCopy(wordLinks, link);
    const QString copiedLink = facts.link;
    const QPointer<AirAlbumGrid> shown(grid);
    for (const Air::MessageAction action : Air::messageActions(facts)) {
        switch (action) {
        case Air::MessageAction::Reply:
            actions.append({arrow, -90, AirStrings::text(AirText::MessageReply), false, false,
                            [this, first, quoted, carried] {
                                menuEntry = first;
                                if (repliesElsewhere(first)) {
                                    replyElsewhere(first);
                                } else if (startReply(first, quoted, carried)) {
                                    msgEdit->setFocus();
                                }
                            }});
            break;
        case Air::MessageAction::Edit:
            // KHANDAQ (task 24): Edit changes the caption of the album.
            actions.append({QStringLiteral("edit"), 0, AirStrings::text(AirText::MessageEdit),
                            false, false, [this, captionIdx] { startCaptionEdit(captionIdx); }});
            break;
        case Air::MessageAction::Pin:
        case Air::MessageAction::Unpin:
            actions.append({QStringLiteral("pin"), 0,
                            AirStrings::text(action == Air::MessageAction::Pin
                                                 ? AirText::MessagePin
                                                 : AirText::MessageUnpin),
                            false, false, [this, first] { togglePin(first); }});
            break;
        case Air::MessageAction::CopyCaption:
            actions.append({QStringLiteral("copy"), 0, AirStrings::text(AirText::AlbumCopyCaption),
                            false, false, [caption] {
                                // KHANDAQ (task 27): without the removed emoji.
                                QGuiApplication::clipboard()->setText(EmojiRules::typed(caption));
                            }});
            break;
        case Air::MessageAction::CopyLink:
            actions.append({QStringLiteral("link"), 0, AirStrings::text(AirText::MessageCopyLink),
                            false, false, [this, copiedLink] {
                                QGuiApplication::clipboard()->setText(copiedLink);
                                AirToast::post(this, AirStrings::text(AirText::YouLinkCopied));
                            }});
            break;
        case Air::MessageAction::Forward:
            actions.append({arrow, 90, AirStrings::text(AirText::MessageForward), false, false,
                            [this, anchor] { forwardEntries({anchor}); }});
            break;
        case Air::MessageAction::ShowAll:
            // KHANDAQ (inbox #106): an album of Khandaq Community is here already: Show all.
            actions.append({QStringLiteral("eye"), 0, AirStrings::text(AirText::AlbumShowAll),
                            false, false, [shown] {
                                if (AirAlbumGrid* const target = shown.data()) {
                                    target->showAll();
                                }
                            }});
            break;
        case Air::MessageAction::DownloadAll:
            actions.append({QStringLiteral("chevron-down"), 0,
                            AirStrings::text(AirText::AlbumDownloadAll), false, false, [shown] {
                                if (AirAlbumGrid* const target = shown.data()) {
                                    target->acceptAll();
                                }
                            }});
            break;
        case Air::MessageAction::SaveAll:
            actions.append({QStringLiteral("file"), 0, AirStrings::text(AirText::AlbumSaveAll),
                            false, false, [this, here] { saveAlbum(here); }});
            break;
        case Air::MessageAction::SendAgain:
            // KHANDAQ (task 14, 03.12.2026): the items of ours that were not sent go again, each
            // in its cell, as a tap on one sends it.
            actions.append({QStringLiteral("arrow-up"), 0, AirStrings::text(AirText::FileSendAgain),
                            false, false, [shown] {
                                if (AirAlbumGrid* const target = shown.data()) {
                                    target->sendAgainAll();
                                }
                            }});
            break;
        case Air::MessageAction::CancelSending:
            // KHANDAQ (inbox #106): an album of ours that still goes stops from here, as a file
            // of ours does from its Cancel: its cells have no buttons.
            actions.append({QStringLiteral("x"), 0, AirStrings::text(AirText::AlbumCancelSending),
                            false, false, [shown] {
                                if (AirAlbumGrid* const target = shown.data()) {
                                    target->cancelAll();
                                }
                            }});
            break;
        case Air::MessageAction::Delete:
            actions.append({QStringLiteral("trash"), 0, AirStrings::text(AirText::MessageDelete),
                            true, false, [this, anchor] { askToDeleteEntries({anchor}); }});
            break;
        case Air::MessageAction::Report:
            actions.append({QStringLiteral("alert"), 0, AirStrings::text(AirText::MessageReport),
                            false, false, [this, first] { reportEntry(first); }});
            break;
        case Air::MessageAction::Select:
            actions.append({QStringLiteral("check"), 0, AirStrings::text(AirText::MessageSelect),
                            false, false, [this, anchor] { selection->start(anchor); }});
            break;
        case Air::MessageAction::CopyText:
        case Air::MessageAction::CopyPhoto:
        case Air::MessageAction::Translate:
            // An album copies its caption as Copy caption, never one of its pictures.
            break;
        }
    }
    // The address of a link pressed that is not of the words, apart, as a message has it.
    if (!link.isEmpty() && !Air::pressedLink(wordLinks, link)) {
        actions.append({QStringLiteral("link"), 0, copyLinkAction->text(), false, true,
                        [this] { copyLink(); }});
    }
    popup->setActions(actions);
    showMenuFooter(*popup, first);
    popup->popup(globalPos);
    // KHANDAQ (01.12.2026, inbox #102): the whole album stands in the selected tint.
    chatWidget->tintForMenu(anchor, popup);
}

void GenericChatForm::saveAlbum(const QStringList& paths)
{
    if (paths.isEmpty()) {
        return;
    }
    const QString start = QStandardPaths::writableLocation(QStandardPaths::DownloadLocation);
    const QString folder = QFileDialog::getExistingDirectory(
        window(), AirStrings::text(AirText::AlbumSaveAll),
        start.isEmpty() ? QDir::homePath() : start);
    if (folder.isEmpty()) {
        return;
    }
    // Off the window's thread, on the threads of the files of the user: a video may be large. A
    // name taken in the folder gets " (1)", " (2)", as a file accepted by itself does.
    std::ignore = QtConcurrent::run(&Air::fileReads(), [folder, paths] {
        for (const QString& path : paths) {
            const QString target = Air::freeFilePath(
                folder, QFileInfo(path).fileName(),
                [](const QString& candidate) { return QFileInfo::exists(candidate); });
            if (target.isEmpty() || !QFile::copy(path, target)) {
                qWarning() << "saveAlbum: could not copy a file of an album into" << folder;
            }
        }
    });
}
