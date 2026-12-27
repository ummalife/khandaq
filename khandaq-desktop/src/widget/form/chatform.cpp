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

#include "chatform.h"
#include "src/core/khandaqlimits.h"
#include "src/chatlog/chatlinecontentproxy.h"
#include "src/chatlog/chatwidget.h"
#include "src/chatlog/chatmessage.h"
#include "src/chatlog/content/filetransferwidget.h"
#include "src/chatlog/content/text.h"
#include "src/core/core.h"
#include "src/persistence/emojishown.h"
#include "src/core/coreav.h"
#include "src/core/corefile.h"
#include "src/grouplist.h"
#include "src/model/air/airalbum.h"
#include "src/model/air/airconversation.h"
#include "src/model/air/airfileline.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airmodel.h"
#include "src/model/air/airpushpreview.h"
#include "src/model/air/airautodeletepeople.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airreplyheads.h"
#include "src/model/air/airsystemrow.h"
#include "src/model/chathistory.h"
#include "src/model/friend.h"
#include "src/model/group.h"
#include "src/model/names/namerules.h"
#include "src/model/status.h"
#include "src/nexus.h"
#include "src/persistence/history.h"
#include "src/persistence/offlinemsgengine.h"
#include "src/persistence/profile.h"
#include "src/persistence/settings.h"
#include "src/platform/mediaaccess.h"
#include "src/video/netcamview.h"
#include "src/widget/air/airattachmentspanel.h"
#include "src/widget/air/airautodeletemenu.h"
#include "src/widget/air/aircomposer.h"
#include "src/widget/air/airdossier.h"
#include "src/widget/air/airlocal.h"
#include "src/widget/air/airmediaparts.h"
#include "src/widget/air/airmutemenu.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airsource.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtray.h"
#include "src/widget/air/airwallpaperpage.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/chatformheader.h"
#include "src/widget/contentdialogmanager.h"
#include "src/widget/form/loadhistorydialog.h"
#include "src/widget/maskablepixmapwidget.h"
#include "src/widget/searchform.h"
#include "src/widget/style.h"
#include "src/widget/tool/chatquotepreview.h"
#include "src/widget/tool/chattextedit.h"
#include "src/widget/tool/croppinglabel.h"
#include "src/widget/tool/imessageboxmanager.h"
#include "src/widget/tool/screenshotgrabber.h"
#include "src/widget/translator.h"
#include "src/widget/widget.h"

#include <QApplication>
#include <QClipboard>
#include <QDateTime>
#include <QFileDialog>
#include <QFileInfo>
#include <QMenu>
#include <QMimeData>
#include <QPushButton>
#include <QRandomGenerator>
#include <QScrollBar>
#include <QSplitter>
#include <QStringBuilder>

#include <cassert>

/**
 * @brief ChatForm::incomingNotification Notify that we are called by someone.
 * @param friendId Friend that is calling us.
 *
 * @brief ChatForm::outgoingNotification Notify that we are calling someone.
 *
 * @brief stopNotification Tell others to stop notification of a call.
 */
namespace {
constexpr int CHAT_WIDGET_MIN_HEIGHT = 50;
constexpr int SCREENSHOT_GRABBER_OPENING_DELAY = 500;
/** KHANDAQ (task 28): typing ends this long after the last change of the field, as on iOS. */
constexpr int TYPING_NOTIFICATION_DURATION = 4000;
/** The presence words count minutes; reading them twice a minute keeps them right. */
constexpr int HEAD_TICK_MS = 30 * 1000;
/** The tray takes at most this share of the column, so the transcript stays in view. */
constexpr qreal TRAY_SHARE = 0.28;

QString clockText(const QDateTime& time)
{
    // Hours and minutes in the digits of the app's language (DESIGN.md, Digits). KHANDAQ (parity
    // MSG-31): on the system's clock, as the bubble writes them.
    return AirStrings::messageTimeText(time.toLocalTime().time(), Translator::locale());
}
} // namespace

const QString ChatForm::ACTION_PREFIX = QStringLiteral("/me ");

namespace {
using AirText = AirStrings::Text;

/** A call that could not start or be answered: what happened in words, the toxav code for support. */
void showCallFailure(QWidget* anchor, bool answering, const CoreAV::CallError& error,
                     const QString& person)
{
    QString message;
    QString details;
    switch (error.kind) {
    case CoreAV::CallError::Kind::AlreadyInCall:
        message = AirStrings::text(AirText::CallAlreadyOn);
        break;
    case CoreAV::CallError::Kind::NotCalling:
        message = AirStrings::text(AirText::CallNotCalling).arg(Names::isolate(person));
        break;
    case CoreAV::CallError::Kind::None:
    case CoreAV::CallError::Kind::Offline:
    case CoreAV::CallError::Kind::Toxav:
        message = AirStrings::text(AirText::TryAgain);
        if (error.code != 0) {
            details =
                QStringLiteral("%1 %2")
                    .arg(answering ? QStringLiteral("toxav_answer") : QStringLiteral("toxav_call"))
                    .arg(error.code);
        }
        break;
    }
    AirDialog::notice(anchor,
                      AirStrings::text(answering ? AirText::CallAnswerFailedTitle
                                                 : AirText::CallStartFailedTitle),
                      message, details);
}
} // namespace

namespace {
QString secondsToDHMS(quint32 duration)
{
    QString res;
    QString cD = ChatForm::tr("Call duration: ");
    quint32 seconds = duration % 60;
    duration /= 60;
    quint32 minutes = duration % 60;
    duration /= 60;
    quint32 hours = duration % 24;
    quint32 days = duration / 24;

    // I assume no one will ever have call longer than a month
    if (days) {
        return cD + res.asprintf("%dd%02dh %02dm %02ds", days, hours, minutes, seconds);
    }

    if (hours) {
        return cD + res.asprintf("%02dh %02dm %02ds", hours, minutes, seconds);
    }

    if (minutes) {
        return cD + res.asprintf("%02dm %02ds", minutes, seconds);
    }

    return cD + res.asprintf("%02ds", seconds);
}
} // namespace

ChatForm::ChatForm(Profile& profile_, Friend* chatFriend, IChatLog& chatLog_,
    IMessageDispatcher& messageDispatcher_, DocumentCache& documentCache_,
    SmileyPack& smileyPack_, CameraSource& cameraSource_, Settings& settings_,
    Style& style_, IMessageBoxManager& messageBoxManager,
    ContentDialogManager& contentDialogManager_, FriendList& friendList_,
    GroupList& groupList_)
    : GenericChatForm(profile_.getCore(), chatFriend, chatLog_, messageDispatcher_,
        documentCache_, smileyPack_, settings_, style_, messageBoxManager, friendList_,
        groupList_)
    , core{profile_.getCore()}
    , f(chatFriend)
    , isTyping{false}
    , lastCallIsVideo{false}
    , cameraSource{cameraSource_}
    , settings{settings_}
    , style{style_}
    , contentDialogManager{contentDialogManager_}
    , profile{profile_}
{
    setName(f->getDisplayedName());

    // The head: the person's tile, the name that unfolds the dossier and presence under it.
    // The status message moved into the dossier, under the name.
    headWidget->setTile(f->getDisplayedName(), Air::toneIndex(f->getPublicKey().toString()),
                        AirTile::Kind::Person);
    headWidget->setDossierEnabled(true);
    headWidget->setNameEditable(false);

    typingTimer.setSingleShot(true);

    callDurationTimer = nullptr;

    chatWidget->setMinimumHeight(CHAT_WIDGET_MIN_HEIGHT);
    chatWidget->setPersonOnline(Status::isOnline(f->getStatus()));
    chatWidget->setPersonName(Air::shortName(f->getDisplayedName()));

    // A call is a band under the name (E9), so the transcript stays in view.
    callBand = new AirCallBand(this);
    headWidget->addBand(callBand);
    connect(callBand, &AirCallBand::answerRequested, this, &ChatForm::answerIncoming);
    connect(callBand, &AirCallBand::declineRequested, this, &ChatForm::onRejectCallTriggered);
    connect(callBand, &AirCallBand::endRequested, this, [this] {
        CoreAV* const av = core.getAv();
        if (av->isCallStarted(f)) {
            av->cancelCall(f->getId());
        }
    });
    connect(callBand, &AirCallBand::microphoneToggled, this, &ChatForm::onMicMuteToggle);
    connect(callBand, &AirCallBand::soundToggled, this, &ChatForm::onVolMuteToggle);
    connect(callBand, &AirCallBand::waitCancelled, this, &ChatForm::cancelWaiting);
    // KHANDAQ (CALL-04, 13.12.2026): Camera of the small window of the call, as Camera of the stage.
    connect(callBand, &AirCallBand::cameraToggled, this, &ChatForm::onCameraToggle);

    // Between the transcript and the field: the messages the network gave up on, each in its own
    // row, then the tray of those waiting for the person.
    queueLog = qobject_cast<ChatHistory*>(&chatLog_);
    failedList = new AirFailedList(this);
    tray = new AirTray(this);
    tray->limitTo(this, TRAY_SHARE);
    contentLayout->insertWidget(3, tray);
    contentLayout->insertWidget(3, failedList);
    if (queueLog) {
        connect(queueLog, &ChatHistory::queueChanged, this, &ChatForm::refreshQueue);
    }
    connect(tray, &AirTray::editRequested, this, &ChatForm::editQueued);
    connect(tray, &AirTray::cancelRequested, this, &ChatForm::cancelQueued);
    connect(failedList, &AirFailedList::retryRequested, this, &ChatForm::retryQueued);
    connect(failedList, &AirFailedList::editRequested, this, &ChatForm::editQueued);
    connect(failedList, &AirFailedList::cancelRequested, this, &ChatForm::cancelQueued);
    msgEdit->setEditLastHandler([this] { return editLastQueued(); });

    // The dossier unfolds over this conversation from its head.
    dossier = new AirDossier(this);
    connect(headWidget, &ChatFormHeader::dossierToggled, this, &ChatForm::toggleDossier);
    connect(dossier, &AirDossier::openChanged, headWidget, &ChatFormHeader::setDossierOpen);
    connect(dossier, &AirDossier::renameRequested, this, &ChatForm::beginRename);
    // KHANDAQ (task 16, stage 3, part 2): Wallpaper in the dossier opens the chat's page; its Back
    // returns to the dossier.
    connect(dossier, &AirDossier::wallpaperRequested, this,
            [this] { openWallpaper([this] { showDossier(); }); });
    // KHANDAQ (task 16, hand pass 08.12.2026): an open dossier says the wallpaper the chat draws now, also after a
    // change made while it stays open (Wallpaper from the chat's menu, Settings, Restore default appearance).
    connect(&settings, &Settings::chatWallpaperChanged, this, [this] {
        if (dossier->isOpen()) {
            dossier->setInfo(dossierInfo());
        }
    });
    // KHANDAQ (task 19C, CNT-14): Mute notifications in the dossier opens the menu of the bell.
    connect(dossier, &AirDossier::notificationsMenuRequested, this, [this](const QPoint& globalPos) {
        if (!airLocal) {
            return;
        }
        QMenu muteMenu(dossier);
        AirMuteMenu::fill(muteMenu, AirMuteMenu::Chat{airLocal, f->getPublicKey()}, dossier);
        muteMenu.exec(globalPos);
    });
    // KHANDAQ (task 31, docs/AUTO-DELETE.md section 9, rule 2): Auto-delete messages opens its
    // choices under the row.
    connect(dossier, &AirDossier::autoDeleteMenuRequested, this, &ChatForm::chooseAutoDelete);
    // KHANDAQ (task 19C, CNT-12): Clear history, asked in the dossier: the log takes what waits
    // for the person with it (ChatHistory::clearHistory).
    connect(dossier, &AirDossier::clearHistoryRequested, this, [this] {
        if (!chatLog.clearHistory()) {
            AirDialog::notice(this, AirStrings::text(AirStrings::Text::ErrorClearHistoryTitle),
                              AirStrings::text(AirStrings::Text::TryAgain));
        }
    });
    connect(dossier, &AirDossier::verifiedChanged, this, [this](bool verified) {
        if (airLocal) {
            airLocal->setVerified(f->getPublicKey(), verified);
        }
    });
    connect(dossier, &AirDossier::removeRequested, this, [this] {
        dossier->close();
        emit removeFriendRequested(f->getPublicKey());
    });
    connect(dossier, &AirDossier::blockRequested, this, [this] {
        dossier->close();
        // The key is listed before anything else, so a request that lands meanwhile is dropped.
        if (airLocal) {
            airLocal->block(f->getPublicKey());
        }
        emit blockFriendRequested(f->getPublicKey());
    });
    // A received file opens as from the file list and the transfer: an executable asks first.
    IMessageBoxManager* const messageBoxes = &messageBoxManager;
    connect(dossier, &AirDossier::fileOpenRequested, this, [messageBoxes](const QString& path) {
        messageBoxes->confirmExecutableOpen(QFileInfo(path));
    });
    // KHANDAQ (parity MSG-14, 02.12.2026): Attachments lists the files of this conversation in the
    // order of its transcript, and a file that comes while it is open.
    dossier->attachments()->follow(chatLog, false);
    // KHANDAQ (MED-29, docs/CHAT-GALLERY.md): its items go at the ends their auto-delete set, an
    // album says the caption the log reads, and Show in chat brings the message up in the log.
    AirAttachmentsPanel* const gallery = dossier->attachments();
    gallery->setEndOf([this](const QByteArray& fileId) -> qint64 {
        // Read once: GCC sees QPointer read twice as a possible null (-Werror=null-dereference).
        const Air::AutoDelete::People* const people = autoDelete.data();
        return people ? people->expiresOf(Air::fileEntryKey(f->getPublicKey().toString(), fileId))
                      : 0;
    });
    const QPointer<ChatWidget> transcript(chatWidget);
    gallery->setCaptionOf([transcript](const Air::Attachment& file) {
        const ChatWidget* const shown = transcript.data();
        return shown ? shown->albumCaptionOf(file.fileId, file.timeMs) : QString();
    });
    connect(gallery, &AirAttachmentsPanel::messageRequested, this,
            [this](const Air::Attachment& file) {
                dossier->close();
                if (!chatWidget->showFileEntry(file.fileId, file.ours, file.timeMs)) {
                    AirToast::post(chatWidget,
                                   AirStrings::text(AirStrings::Text::MessageNotOnDevice));
                }
            });
    // The photo goes to the head and, when open, the dossier: both exist from here on.
    refreshPhoto();

    headLater.setSingleShot(true);
    headLater.setInterval(0);
    // KHANDAQ (task 19A, 03.12.2026): what changes for everybody at once (the list, a member who
    // came, our own node) is said again by the conversation that shows, or its call stage, not by
    // every hidden one; a hidden one says it when it shows (showEvent).
    connect(&headLater, &QTimer::timeout, this, [this] {
        if (isVisible() || (netcam && netcam->isVisible())) {
            refreshHead();
        }
    });
    headTicker.setInterval(HEAD_TICK_MS);
    connect(&headTicker, &QTimer::timeout, this, &ChatForm::refreshHead);
    // KHANDAQ (28.11.2026, review): an edit toxcore did not take while they are online goes again
    // a while later (sendPendingEdits).
    editRetry.setSingleShot(true);
    connect(&editRetry, &QTimer::timeout, this, &ChatForm::sendPendingEdits);
    connect(msgEdit, &ChatTextEdit::textChanged, this, &ChatForm::refreshCounter);
    connect(quotePreview, &ChatQuotePreview::changed, this, &ChatForm::refreshCounter);

    const CoreFile* coreFile = core.getCoreFile();
    connect(&profile, &Profile::friendAvatarChanged, this, &ChatForm::onAvatarChanged);
    connect(coreFile, &CoreFile::fileReceiveRequested, this, &ChatForm::updateFriendActivityForFile);
    connect(coreFile, &CoreFile::fileSendStarted, this, &ChatForm::updateFriendActivityForFile);
    // KHANDAQ (MED-07): the words that caption a file go once its offer went. Queued: the core tells it on the
    // thread that sent the file, this one, before the words of the Send are held; and after the window puts the
    // file's entry in the log (Widget::dispatchFile, queued and connected first), so they stand after it.
    connect(
        coreFile, &CoreFile::fileSendStarted, this,
        [this](ToxFile file) {
            if (file.friendId == f->getId() && wordsAfterFiles.waiting()) {
                offeredNotEntered.insert(file.filePath, file.resumeFileId);
                sendWordsOfEnteredFiles();
            }
        },
        Qt::QueuedConnection);
    // The window may put the entry in later, behind the reading of other offers (Widget::dispatchFile).
    connect(&chatLog, &IChatLog::itemUpdated, this, [this] {
        if (!offeredNotEntered.isEmpty()) {
            sendWordsOfEnteredFiles();
        }
    });
    connect(
        coreFile, &CoreFile::fileSendFailed, this,
        [this](uint32_t friendId, const QString& fileName) {
            if (friendId == f->getId()) {
                sendWaitedWords(wordsAfterFiles.failed(fileName));
            }
        },
        Qt::QueuedConnection);
    wordsAfterWait.setSingleShot(true);
    wordsAfterWait.setInterval(wordsAfterFileMs);
    connect(&wordsAfterWait, &QTimer::timeout, this, [this] {
        offeredNotEntered.clear();
        sendWaitedWords(wordsAfterFiles.all());
    });
    connect(&core, &Core::friendTypingChanged, this, &ChatForm::onFriendTypingChanged);
    connect(chatFriend, &Friend::statusChanged, this, &ChatForm::onFriendStatusChanged);

    const CoreAV* av = core.getAv();
    connect(av, &CoreAV::avInvite, this, &ChatForm::onAvInvite);
    connect(av, &CoreAV::avStart, this, &ChatForm::onAvStart);
    connect(av, &CoreAV::avEnd, this, &ChatForm::onAvEnd);

    connect(headWidget, &ChatFormHeader::callTriggered, this, &ChatForm::onCallTriggered);
    connect(headWidget, &ChatFormHeader::videoCallTriggered, this, &ChatForm::onVideoCallTriggered);
    connect(headWidget, &ChatFormHeader::micMuteToggle, this, &ChatForm::onMicMuteToggle);
    connect(headWidget, &ChatFormHeader::volMuteToggle, this, &ChatForm::onVolMuteToggle);
    connect(sendButton, &QPushButton::pressed, this, &ChatForm::callUpdateFriendActivity);
    connect(msgEdit, &ChatTextEdit::enterPressed, this, &ChatForm::callUpdateFriendActivity);
    connect(msgEdit, &ChatTextEdit::textChanged, this, &ChatForm::onTextEditChanged);
    takePastedImages();

    connect(&typingTimer, &QTimer::timeout, this, &ChatForm::stopTyping);

    // reflect name changes in the header
    // KHANDAQ (names, 30.11.2026, NAMES.md §3.3): an alias is a name of ours for them: the rename
    // takes only one the name rules take, and Friend::setAlias refuses any other.
    headWidget->checkRenameAsName();
    connect(headWidget, &ChatFormHeader::nameChanged, this,
            [=](const QString& newName) { f->setAlias(newName); });

    connect(bodySplitter, &QSplitter::splitterMoved, this, &ChatForm::onSplitterMoved);

    connect(f, &Friend::extensionSupportChanged, this, &ChatForm::onExtensionSupportChanged);
    // KHANDAQ (names, 30.11.2026, NAMES.md §9, audit X-3): the quote of a reply names the person or
    // us as this device does, found by the end of the key its head carries, and no longer by the
    // name the head carries. KHANDAQ (01.12.2026, #102): and in the tone they have here.
    chatWidget->setReplyAuthors([this](const QString& keyEnd) -> Air::QuotedAuthor {
        const QString key = f->getPublicKey().toString();
        if (!Air::isEndOfKey(keyEnd, key)) {
            return Air::QuotedAuthor();
        }
        const QString name =
            Air::quotedName(f->getDisplayedName(),
                            f->hasAlias() ? f->getNameWithoutSuffix() : QString(), key,
                            Names::fallbackLabel(key, Names::Role::Contact));
        return Air::QuotedAuthor(Air::QuotedAuthor::Kind::Person, name, Air::toneIndex(key));
    });
    // KHANDAQ (02.12.2026, inbox #113): the line over a forward an older version wrote with its
    // word for its author names them by the name they gave themselves (replyAuthorOf).
    chatWidget->setOwnNames([this](const ChatLogItem& item) { return replyAuthorOf(item).name; });
    connect(f, &Friend::displayedNameChanged, chatWidget, &ChatWidget::refreshNamedParts);
    connect(f, &Friend::displayedNameChanged, this, [this] {
        refreshName();
        // The tray names the person too.
        refreshQueue();
        headLater.start();
    });
    connect(&profile, &Profile::friendAvatarRemoved, this, [this](const ToxPk& friendPk) {
        if (friendPk == f->getPublicKey()) {
            QTimer::singleShot(0, this, &ChatForm::refreshPhoto);
        }
    });

    updateCallButtons();
    refreshQueue();
    refreshHead();

    setAcceptDrops(true);
    retranslateUi();
    Translator::registerHandler(std::bind(&ChatForm::retranslateUi, this), this);
}

AirCallBand* ChatForm::callBandOfChat() const
{
    return callBand;
}

ChatForm::~ChatForm()
{
    Translator::unregister(this);
}

void ChatForm::setStatusMessage(const QString& newMessage)
{
    // The status message shows in the dossier, under the name.
    std::ignore = newMessage;
    if (dossier->isOpen()) {
        dossier->setInfo(dossierInfo());
    }
}

void ChatForm::setAir(AirSource* source, AirLocal* local)
{
    airSource = source;
    airLocal = local;
    if (airSource) {
        connect(airSource, &AirSource::changed, &headLater, QOverload<>::of(&QTimer::start));
        // KHANDAQ (UX-1, 03.12.2026): while our own node is not online, what we sent waits in the
        // tray, with the mark of waiting, as for a person who is offline.
        const auto followNode = [this] {
            chatWidget->setPersonOnline(personReachable());
            refreshQueue();
        };
        connect(airSource, &AirSource::networkChanged, this, followNode);
        followNode();
        // KHANDAQ (beta ideas 2026-11-20): what the field holds, typed and not sent, shows in the
        // row as a draft; sending empties the field and with it the draft.
        connect(msgEdit, &ChatTextEdit::textChanged, this, [this] {
            // KHANDAQ (28.11.2026): the words of an edit are no draft; the draft comes back with
            // the field once the edit ends (GenericChatForm::endEdit).
            if (airSource && !isEditing()) {
                airSource->setDraft(AirSource::friendEntryId(f->getPublicKey()), draftText());
            }
        });
    }
    if (airLocal) {
        // KHANDAQ (sounds v2, 30.11.2026): Mute notifications from the header (rule 15).
        AirMuteMenu::attach(*headWidget, AirMuteMenu::Chat{airLocal, f->getPublicKey()});
        connect(airLocal, &AirLocal::changed, this, [this](const ToxPk& friendPk) {
            if (friendPk == f->getPublicKey()) {
                headLater.start();
                // KHANDAQ (10.12.2026): an open dossier says the mute chosen from its menu.
                if (dossier->isOpen()) {
                    dossier->setInfo(dossierInfo());
                }
            }
        });
        // KHANDAQ (inbox #81): a member behind the person was kept: the group they are online in.
        connect(airLocal, &AirLocal::memberContactsChanged, &headLater,
                QOverload<>::of(&QTimer::start));
        // A member came or went, the group connected, or a while passed (Core polls each group
        // every 30 s, so a group that lost its connection is seen too): the open conversation says
        // where the person is online.
        const auto whereOnline = [this] {
            if (isVisible()) {
                headLater.start();
            }
        };
        connect(&core, &Core::groupPeerlistChanged, this, whereOnline);
        // KHANDAQ (task 19A, PWR-02): a join or an exit comes alone now, not as a change of the list.
        connect(&core, &Core::groupPeerJoined, this, whereOnline);
        connect(&core, &Core::groupPeerExited, this, whereOnline);
        // KHANDAQ (0.2.57): the person's read receipts turn our messages seen as they come.
        connect(airLocal, &AirLocal::seenChanged, this, [this](const ToxPk& friendPk) {
            if (friendPk == f->getPublicKey()) {
                chatWidget->setSeenUpTo(airLocal->seenUpTo(friendPk));
            }
        });
        chatWidget->setSeenUpTo(airLocal->seenUpTo(f->getPublicKey()));
        // KHANDAQ (wave 1, 30.11.2026): when our entries reach them, and the pinned message.
        connect(&chatLog, &IChatLog::itemUpdated, this, &ChatForm::noteDelivery);
        setPinStore(airLocal, AirSource::friendEntryId(f->getPublicKey()));
        // KHANDAQ (28.11.2026): the edits that waited for them when the app last ran wait on.
        for (const Air::LocalStore::PendingEdit& edit : airLocal->pendingEdits(f->getPublicKey())) {
            pendingEdits.insert(edit.wireId, edit.packet);
        }
        if (Status::isOnline(f->getStatus())) {
            sendPendingEdits();
        }
    }
    refreshHead();
}

void ChatForm::refreshName()
{
    const QString name = f->getDisplayedName();
    setName(name);
    headWidget->setTile(name, Air::toneIndex(f->getPublicKey().toString()), AirTile::Kind::Person);
    // The file entries and the call band name the person too.
    chatWidget->setPersonName(Air::shortName(name));
    if (callBand->phase() == AirCallBand::Phase::Waiting) {
        callBand->setPhase(AirCallBand::Phase::Waiting, Air::shortName(name));
    }
    refreshCallFace();
}

void ChatForm::refreshHead()
{
    const bool online = Status::isOnline(f->getStatus());
    const Air::Reach reach = airSource ? airSource->reachOf(*f)
                             : online  ? Air::Reach::direct()
                                       : Air::Reach::awayLongAgo();
    // KHANDAQ (UX-1, 02.12.2026): while our own node is not online, nothing of the person's
    // presence is known: the line says the state of our node in the words of the Network screen,
    // with no link and nobody online now (head-and-field, "Our own node is off or connecting").
    const Air::NetworkState self =
        airSource ? airSource->networkState() : Air::NetworkState::Direct;
    const bool nodeOnline = Air::nodeOnline(self);
    // KHANDAQ (inbox #81): not linked to us, but online in one of our groups.
    const QString seenIn = nodeOnline ? groupSeen(reach) : QString();
    // KHANDAQ (task 19A, 03.12.2026): the person's presence in one place, this line: "online",
    // with no time and no link mark; the link is the dossier's.
    headWidget->setPresence(nodeOnline ? AirStrings::presenceText(reach, friendTyping, seenIn)
                                       : AirStrings::networkTitle(self));
    if (netcam) {
        // KHANDAQ (calls stage, 26.11): the head of the stage in full screen shows the link too.
        netcam->setLink(nodeOnline ? Air::linkState(reach) : Air::LinkState::None);
    }

    // The line under the field: only what our own node does to a message sent now.
    const Air::ComposeHint hint = Air::ComposeHint::make(false, true, self);
    composer->setHint(AirStrings::composeHintText(hint), hint.dot);

    if (dossier->isOpen()) {
        dossier->setInfo(dossierInfo());
    }
}

QString ChatForm::groupSeen(const Air::Reach& reach)
{
    if (!airLocal || !airSource || reach.isLive()) {
        return QString();
    }
    const QVector<Air::LocalStore::MemberContact> links =
        airLocal->membersOfContact(f->getPublicKey());
    QVector<GroupId> groups;
    QHash<QString, Air::GroupSighting> sightings;
    bool seenAnywhere = false;
    for (const Air::LocalStore::MemberContact& link : links) {
        const GroupId groupId(QByteArray::fromHex(link.groupKey.toLatin1()));
        const Group* const group = groupList.findGroup(groupId);
        if (!group) {
            // A group we left, or one not in the list yet.
            continue;
        }
        const int groupNumber = static_cast<int>(group->getId());
        const bool memberOnline = core.isGroupMemberOnline(groupNumber, ToxPk(link.memberKey));
        const int connection = core.getGroupConnection(groupNumber);
        // As the group's own screen has it: synced, or still connecting with someone reached.
        const bool connected = connection == 1 || (connection == 0 && memberOnline);
        const QString id = AirSource::groupEntryId(groupId);
        if (!sightings.contains(id)) {
            groups.append(groupId);
        }
        // Two members of one group behind the person (they joined it again): either shows them.
        Air::GroupSighting& sighting = sightings[id];
        sighting.connected = sighting.connected || connected;
        sighting.memberOnline = sighting.memberOnline || memberOnline;
        seenAnywhere = seenAnywhere || (connected && memberOnline);
    }
    if (!seenAnywhere) {
        // No group shows them now: the list need not be ordered.
        return QString();
    }
    QVector<Air::GroupSighting> inOrder;
    for (const Air::Entry& row : airSource->groupsInListOrder(groups)) {
        Air::GroupSighting sighting = sightings.value(row.id);
        sighting.name = row.title;
        inOrder.append(sighting);
    }
    const int seen = Air::groupSeenIn(reach, inOrder);
    return seen < 0 ? QString() : inOrder.at(seen).name;
}

bool ChatForm::personReachable() const
{
    return Status::isOnline(f->getStatus())
           && (!airSource || Air::nodeOnline(airSource->networkState()));
}

void ChatForm::refreshQueue()
{
    QVector<AirQueueItem> waiting;
    QVector<AirQueueItem> failed;
    if (queueLog) {
        for (const ChatHistory::QueuedMessage& message : queueLog->queuedMessages()) {
            AirQueueItem item;
            item.id = message.outboxId;
            item.time = clockText(message.timestamp);
            // The words, as the transcript shows them: a reply without its header.
            const QString words = AirStrings::transcriptWords(message.text);
            item.text = message.isAction ? ChatForm::ACTION_PREFIX + words : words;
            (message.failed ? failed : waiting).append(item);
        }
    }
    // "In transit" only while the person is away: online, the same messages are leaving or sent,
    // and the transcript shows them. KHANDAQ (UX-1, 03.12.2026): or while our own node is.
    const bool online = personReachable();
    failedList->setItems(failed);
    tray->setItems(online ? QVector<AirQueueItem>{} : waiting,
                   Air::shortName(f->getDisplayedName()), online,
                   !airSource || Air::nodeOnline(airSource->networkState()), wakesPhone());
    // The rows of the unsent messages are made afresh: they join the order where they stand.
    orderTabs();
    // The question of Clear history says how many of them it takes.
    if (dossier->isOpen()) {
        dossier->setInfo(dossierInfo());
    }
}

void ChatForm::orderTabs()
{
    // The field and the buttons beside it were made before the rows and the tray, so the chain
    // would reach them first. The rows are taken in the order they were made: rows made afresh
    // stand at the end of the chain, so in its order they would come before the tray's chevron.
    QList<QWidget*> order{chatWidget};
    order << AirFocus::made(failedList) << AirFocus::made(tray) << AirFocus::stops(composer);
    AirFocus::chain(order);
}

void ChatForm::refreshCounter()
{
    // The room left once a tenth of a message remains; past the limit the text goes in parts. The
    // quote or the header of a reply goes in front of the words and takes room too.
    // KHANDAQ (parity 28.11.2026): counted, not encoded, at each key.
    const int bytes = Air::utf8Length(outgoingText());
    // KHANDAQ (28.11.2026): an edit goes whole in one packet (Air::editTextLimitBytes).
    const int limit =
        isEditing() ? Air::editTextLimitBytes : static_cast<int>(core.getMaxMessageSize());
    const Air::ComposeRoom room = Air::composeRoom(bytes, limit);
    composer->setCounter(room.shown ? AirStrings::composeCounterText(room.left) : QString());
}

void ChatForm::refreshPhoto()
{
    QPixmap loaded;
    const QByteArray avatarData = profile.loadAvatarData(f->getPublicKey());
    if (!avatarData.isEmpty()) {
        loaded.loadFromData(avatarData);
    }
    photo = loaded;
    headWidget->setAvatar(photo);
    if (dossier->isOpen()) {
        dossier->setInfo(dossierInfo());
    }
    refreshCallFace();
}

void ChatForm::refreshCallFace()
{
    // KHANDAQ (CALL-04, 13.12.2026): the small window of the call draws them as the head does.
    AirTile::Face face;
    face.title = f->getDisplayedName();
    face.tone = Air::toneIndex(f->getPublicKey().toString());
    face.kind = AirTile::Kind::Person;
    face.photo = photo;
    callBand->setFace(face);
}

void ChatForm::toggleDossier()
{
    if (dossier->isOpen()) {
        dossier->close();
        return;
    }
    dossier->setInfo(dossierInfo());
    dossier->open();
}

QLocale ChatForm::interfaceLocale() const
{
    const QString code = settings.getTranslation();
    return code.isEmpty() ? QLocale::system() : QLocale(code);
}

void ChatForm::setAutoDelete(Air::AutoDelete::People* people)
{
    autoDelete = people;
    if (people) {
        // A change taken here or from the person, or our change confirmed: the row and the head
        // say it at once.
        connect(people, &Air::AutoDelete::People::heldChanged, this, [this](const QString& chat) {
            if (chat.compare(f->getPublicKey().toString(), Qt::CaseInsensitive) != 0) {
                return;
            }
            showAutoDeleteTimer();
            if (dossier->isOpen()) {
                dossier->setInfo(dossierInfo());
            }
        });
    }
    showAutoDeleteTimer();
}

void ChatForm::chooseAutoDelete(const QPoint& globalPos)
{
    if (!autoDelete) {
        return;
    }
    const QString chat = f->getPublicKey().toString();
    const Air::AutoDelete::Held held = autoDelete->held(chat);
    const qint64 current = held.timer.version > 0 ? held.timer.period : 0;
    // Under the choices, always the note of older clients; while our change waits, what the
    // person is told under the row (section 11, rule 3).
    QStringList notes{AirStrings::text(AirStrings::Text::AutoDeleteNotePerson),
                      AirStrings::text(AirStrings::Text::AutoDeleteNoteOld)};
    switch (Air::AutoDelete::noticeOf(held, QDateTime::currentMSecsSinceEpoch())) {
    case Air::AutoDelete::Notice::None:
        break;
    case Air::AutoDelete::Notice::Waiting:
        notes.append(AirStrings::text(AirStrings::Text::AutoDeleteWaiting)
                         .arg(Names::isolate(f->getDisplayedName())));
        break;
    case Air::AutoDelete::Notice::Unsupported:
        notes.append(AirStrings::text(AirStrings::Text::AutoDeleteUnsupported)
                         .arg(Names::isolate(f->getDisplayedName())));
        break;
    }
    const qint64 chosen = AirAutoDeleteMenu::choose(dossier, globalPos, current, notes);
    if (chosen >= 0 && autoDelete) {
        autoDelete->change(chat, chosen, false);
    }
}

void ChatForm::showAutoDeleteTimer()
{
    qint64 period = 0;
    if (autoDelete) {
        const Air::AutoDelete::Held held = autoDelete->held(f->getPublicKey().toString());
        period = held.timer.version > 0 ? held.timer.period : 0;
    }
    headWidget->setAutoDeleteTimer(period > 0 ? AirStrings::text(AirStrings::Text::AutoDeleteSpoken)
                                                    .arg(AirStrings::autoDeletePeriod(period))
                                              : QString());
}

qint64 ChatForm::menuExpires(ChatLogIdx idx) const
{
    if (!autoDelete || idx < chatLog.getFirstIdx() || idx >= chatLog.getNextIdx()) {
        return 0;
    }
    const ChatLogItem& item = chatLog.at(idx);
    const QString chat = f->getPublicKey().toString();
    switch (item.getContentType()) {
    case ChatLogItem::ContentType::message:
        return autoDelete->expiresOf(Air::textEntryKey(chat, item.getSender().toString(),
                                                       item.getTimestamp().toMSecsSinceEpoch()));
    case ChatLogItem::ContentType::fileTransfer:
        return autoDelete->expiresOf(
            Air::fileEntryKey(chat, item.getContentAsFile().file.resumeFileId));
    case ChatLogItem::ContentType::systemMessage:
        break;
    }
    return 0;
}

AirDossierInfo ChatForm::dossierInfo() const
{
    const ToxPk& friendPk = f->getPublicKey();
    const bool online = Status::isOnline(f->getStatus());

    AirDossierInfo info;
    info.locale = interfaceLocale();
    info.name = f->getDisplayedName();
    // KHANDAQ (task 27, docs/DESIGN-emoji.md): the status as drawn, without the emoji the rules hide.
    info.statusMessage = EmojiShown::drawn(f->getStatusMessage()).trimmed();
    info.tone = Air::toneIndex(friendPk.toString());
    info.photo = photo;
    info.publicKey = friendPk.toString();
    info.address = airLocal ? airLocal->contactAddress(friendPk) : QString();
    const Air::Reach reach = airSource ? airSource->reachOf(*f)
                             : online  ? Air::Reach::direct()
                                       : Air::Reach::awayLongAgo();
    info.link = Air::linkState(reach);
    info.network = airSource ? airSource->networkState() : Air::NetworkState::Direct;
    // KHANDAQ (10.12.2026, docs/SOUNDS.md rule 11): until when it is muted, and its sound.
    if (airLocal) {
        info.mutedUntil = airLocal->mutedUntil(friendPk);
        info.chatSound = airLocal->chatSound(friendPk);
    }
    info.wallpaper = AirWallpaperPage::chatValueOf(settings.getDrawnChatWallpaperOf(wallpaperKey()));
    info.waiting = queueLog ? static_cast<int>(queueLog->queuedMessages().size()) : 0;
    // KHANDAQ (task 31, docs/AUTO-DELETE.md sections 9 and 11): the timer and the notice under it.
    if (autoDelete) {
        const Air::AutoDelete::Held held = autoDelete->held(friendPk.toString());
        info.autoDelete = held.timer.version > 0 ? held.timer.period : 0;
        info.autoDeleteNotice = Air::AutoDelete::noticeOf(held, QDateTime::currentMSecsSinceEpoch());
        info.autoDeleteNoticeTurnsAtMs =
            !held.confirmed && held.sentAtMs > 0 ? held.sentAtMs + Air::AutoDelete::unconfirmedAfterMs : 0;
    }
    const QDateTime verified = airLocal ? airLocal->verifiedAt(friendPk) : QDateTime();
    if (verified.isValid()) {
        const QString date =
            info.locale.toString(verified.toLocalTime().date(), QLocale::LongFormat);
        info.verifiedDate = AirStrings::localDigits(date, info.locale);
    }
    return info;
}

void ChatForm::editQueued(qint64 id)
{
    if (!queueLog) {
        return;
    }
    // KHANDAQ (parity MSG-03, X-9 3.1): a text that never left changes where it waits, under
    // "Editing", as Edit of its menu changes it.
    ChatLogIdx waiting{0};
    if (queueLog->queuedIdx(id, &waiting) && editWayOf(waiting) == Air::EditWay::InPlace) {
        startEdit(waiting);
        return;
    }
    for (const ChatHistory::QueuedMessage& message : queueLog->queuedMessages()) {
        if (message.outboxId != id) {
            continue;
        }
        // KHANDAQ (0.2.58): a reply comes back as it was written: its quote over the field, its
        // words in it.
        Air::ReplyMeta reply;
        // The head in the form replyHead writes, its words after it (replyHeadLength).
        const int headLength = message.isAction ? 0 : Air::replyHeadLength(message.text);
        const bool replied = headLength > 0 && Air::readReplyHead(message.text, &reply);
        const QString words = replied ? message.text.mid(headLength) : message.text;
        const QString text = message.isAction ? ChatForm::ACTION_PREFIX + words : words;
        // KHANDAQ (28.11.2026): an edit of a sent message gives the field back first.
        endEdit();
        // The message comes back into the field; a draft already there stays in front of it.
        queueLog->cancelQueuedMessage(id);
        if (replied) {
            const bool self = reply.authorKey == Air::keyTail(core.getSelfPublicKey().toString());
            // KHANDAQ (02.12.2026, inbox #115): as it goes out now, and named as startReply does.
            reply = Air::sentHead(reply, self);
            const bool person = reply.authorKey == Air::keyTail(f->getPublicKey().toString());
            quotePreview->setReply(reply,
                                   person && !reply.authorName.isEmpty() ? f->getDisplayedName()
                                                                         : reply.authorName,
                                   self);
        }
        const QString draft = msgEdit->toPlainText();
        msgEdit->setPlainText(draft.isEmpty() ? text : draft + QLatin1Char('\n') + text);
        msgEdit->moveCursor(QTextCursor::End);
        msgEdit->setFocus();
        return;
    }
}

void ChatForm::cancelQueued(qint64 id)
{
    if (queueLog) {
        queueLog->cancelQueuedMessage(id);
    }
}

void ChatForm::retryQueued(qint64 id)
{
    if (!queueLog) {
        return;
    }
    for (const ChatHistory::QueuedMessage& message : queueLog->queuedMessages()) {
        if (message.outboxId == id && message.failed) {
            // The same text goes again as a new message; the failed one leaves the conversation.
            // KHANDAQ (0.2.57): with the msgV3 id it went with, so that a phone that got it after
            // all keeps one copy; the time is new.
            const Message again{message.isAction, message.text, QDateTime(),
                                ExtensionSet(),   {},           message.msgV3Id,
                                QDateTime()};
            queueLog->cancelQueuedMessage(id);
            messageDispatcher.resendMessage(again);
            emit updateFriendActivity(*f);
            return;
        }
    }
}

bool ChatForm::canReactTo(ChatLogIdx idx) const
{
    // A msgV3 id, or a Tox file id.
    constexpr int anchorBytes = 32;
    Air::MessageEffect::Anchor anchor = Air::MessageEffect::Anchor::Text;
    QByteArray id;
    // KHANDAQ (MSG-45): the one rule of the bar of the menu and of a double click.
    Air::QuickReaction::Line line = reactionLineOf(idx, Air::QuickReaction::Line::Chat::Person);
    line.hasId = reactionAnchorOf(idx, &anchor, &id) && id.size() == anchorBytes;
    return Air::QuickReaction::takes(line);
}

void ChatForm::reactTo(ChatLogIdx idx, const QString& emoji)
{
    Air::MessageEffect::Anchor anchor = Air::MessageEffect::Anchor::Text;
    QByteArray id;
    QString own;
    if (!canReactTo(idx) || !reactionAnchorOf(idx, &anchor, &id)
        || !chatLog.toggleOwnReaction(idx, emoji, &own)) {
        return;
    }
    // The state goes, not the change: an older state of the same entry that waits goes no more.
    QByteArray key = id;
    key.prepend(static_cast<char>(anchor == Air::MessageEffect::Anchor::Text ? 1 : 2));
    pendingReactions.insert(key, PendingReaction{anchor, id, own});
    sendPendingReactions();
    const ChatLogItem& item = chatLog.at(idx);
    if (!own.isEmpty() && item.getSender() == f->getPublicKey()) {
        const bool file = anchor == Air::MessageEffect::Anchor::File;
        emit reactionAdded(id, own,
                           file ? Air::PushPreview::fileKind(item.getContentAsFile().file.fileName)
                                : QStringLiteral("text"),
                           file ? QString() : Air::plainMessageBody(item.getContentAsMessage().message.content).trimmed());
    }
}

bool ChatForm::canEdit(ChatLogIdx idx) const
{
    return editWayOf(idx) != Air::EditWay::None;
}

Air::EditWay ChatForm::editWayOf(ChatLogIdx idx) const
{
    if (idx < chatLog.getFirstIdx() || idx >= chatLog.getNextIdx()
        || chatLog.at(idx).getContentType() != ChatLogItem::ContentType::message) {
        return Air::EditWay::None;
    }
    using State = Air::EditFacts::State;
    State state = State::Reached;
    switch (chatLog.at(idx).getContentAsMessage().state) {
    case MessageState::complete:
        break;
    case MessageState::broken:
        state = State::Failed;
        break;
    case MessageState::pending:
        state = queueLog && queueLog->waitsUnsent(idx) ? State::Queued : State::Left;
        break;
    }
    // A msgV3 hash.
    constexpr int anchorBytes = 32;
    return editWayOfText(idx, Air::EditFacts::Chat::Person, state, anchorBytes);
}

bool ChatForm::changeInPlace(ChatLogIdx idx, const QString& raw)
{
    return queueLog && queueLog->changeQueued(idx, raw);
}

void ChatForm::sendEdit(ChatLogIdx idx, const QString& raw)
{
    const QByteArray id = chatLog.at(idx).getContentAsMessage().message.wireId;
    const quint32 now = static_cast<quint32>(QDateTime::currentSecsSinceEpoch());
    const QByteArray packet = Air::friendEditPacket(id, now, raw);
    if (packet.isEmpty() || !chatLog.editOwnText(idx, raw, now)) {
        return;
    }
    // The newest edit of a text goes: an older one that waits goes no more.
    pendingEdits.insert(id, packet);
    sendPendingEdits();
    // One that waits for them waits across a restart too (Android edit_pending).
    if (pendingEdits.contains(id) && airLocal) {
        airLocal->keepPendingEdit(f->getPublicKey(), packet);
    }
}

void ChatForm::sendPendingEdits()
{
    for (auto it = pendingEdits.begin(); it != pendingEdits.end();) {
        if (!core.sendFriendLosslessPacket(f->getId(), it.value())) {
            // Offline: the others would not go either, and all go once they are online.
            // KHANDAQ (28.11.2026, review): online, toxcore had no room for it now: they go again
            // a while later, until they went.
            if (Status::isOnline(f->getStatus())) {
                editRetry.start(Air::editRetryMs(QRandomGenerator::global()->generateDouble()));
            }
            return;
        }
        if (airLocal) {
            airLocal->dropPendingEdit(f->getPublicKey(), it.key());
        }
        it = pendingEdits.erase(it);
    }
}

Air::DeleteFacts ChatForm::deleteFacts(ChatLogIdx idx) const
{
    // A msgV3 id, or a Tox file id: what packet 187 names.
    constexpr int anchorBytes = 32;
    Air::DeleteFacts facts = GenericChatForm::deleteFacts(idx);
    Air::MessageEffect::Anchor anchor = Air::MessageEffect::Anchor::Text;
    QByteArray id;
    facts.anchored = reactionAnchorOf(idx, &anchor, &id) && id.size() == anchorBytes;
    return facts;
}

void ChatForm::deleteEntries(const std::vector<ChatLogIdx>& entries, bool everyone)
{
    if (everyone) {
        const quint32 now = static_cast<quint32>(QDateTime::currentSecsSinceEpoch());
        QVector<QByteArray> ids;
        for (const ChatLogIdx idx : entries) {
            Air::MessageEffect::Anchor anchor = Air::MessageEffect::Anchor::Text;
            QByteArray id;
            const Air::DeleteFacts facts = deleteFacts(idx);
            if (!facts.ours || !facts.anchored || !reactionAnchorOf(idx, &anchor, &id)) {
                continue;
            }
            const QByteArray packet = Air::friendDeletePacket(anchor, id, now);
            if (!packet.isEmpty()) {
                // It takes the place of an edit of the same message that waits.
                pendingEdits.insert(id, packet);
                ids.append(id);
            }
        }
        sendPendingEdits();
        // One that waits for them waits across a restart too, as an edit does.
        for (const QByteArray& id : ids) {
            if (pendingEdits.contains(id) && airLocal) {
                airLocal->keepPendingEdit(f->getPublicKey(), pendingEdits.value(id));
            }
        }
    }
    GenericChatForm::deleteEntries(entries, everyone);
}

Air::MessageFooter ChatForm::menuFooter(ChatLogIdx idx) const
{
    const ChatLogItem& item = chatLog.at(idx);
    Air::FooterFacts facts;
    facts.ours = item.getSender() == core.getSelfPublicKey();
    facts.personal = true;
    // KHANDAQ (parity MSG-30): the words of the mark the log shows on it, the read receipt in it.
    facts.mark = chatWidget->markAt(idx);
    if (airLocal) {
        const ToxPk& friendPk = f->getPublicKey();
        const qint64 timeMs = item.getTimestamp().toMSecsSinceEpoch();
        facts.readAtMs = airLocal->readAt(friendPk, timeMs);
        facts.deliveredAtMs = airLocal->deliveredAt(friendPk, timeMs);
    }
    return Air::messageFooter(facts);
}

bool ChatForm::stopInTransit(ChatLogIdx idx)
{
    const ChatLogItem& item = chatLog.at(idx);
    if (item.getContentType() == ChatLogItem::ContentType::message) {
        // A text of ours in the queue: it goes from the log and from the queue, and never leaves
        // again; the history drops its row at the next start (ChatHistory::takeBackQueued).
        return item.getSender() == core.getSelfPublicKey()
               && item.getContentAsMessage().state == MessageState::pending && queueLog
               && queueLog->takeBackQueued(idx);
    }
    if (item.getContentType() != ChatLogItem::ContentType::fileTransfer) {
        return false;
    }
    const ToxFile& file = item.getContentAsFile().file;
    CoreFile* const coreFile = core.getCoreFile();
    switch (Air::fileStopOnDelete(file.direction == ToxFile::RECEIVING, file.status)) {
    case Air::FileStop::None:
        break;
    case Air::FileStop::CancelSending:
        coreFile->cancelFileSend(file.friendId, file.fileNum);
        break;
    case Air::FileStop::Decline:
        coreFile->rejectFileRecvRequest(file.friendId, file.fileNum);
        break;
    case Air::FileStop::CancelReceiving:
        coreFile->cancelFileRecv(file.friendId, file.fileNum);
        break;
    }
    return false;
}

void ChatForm::noteDelivery(ChatLogIdx idx)
{
    if (!airLocal || idx < chatLog.getFirstIdx() || idx >= chatLog.getNextIdx()) {
        return;
    }
    const ChatLogItem& item = chatLog.at(idx);
    if (item.getSender() != core.getSelfPublicKey()) {
        return;
    }
    bool delivered = false;
    bool failed = false;
    switch (item.getContentType()) {
    case ChatLogItem::ContentType::message: {
        const MessageState state = item.getContentAsMessage().state;
        delivered = state == MessageState::complete;
        failed = state == MessageState::broken;
        break;
    }
    case ChatLogItem::ContentType::fileTransfer: {
        const ToxFile& file = item.getContentAsFile().file;
        if (file.direction != ToxFile::SENDING) {
            return;
        }
        delivered = file.status == ToxFile::FINISHED;
        failed = file.status == ToxFile::BROKEN || file.status == ToxFile::CANCELED;
        break;
    }
    case ChatLogItem::ContentType::systemMessage:
        return;
    }
    if (failed) {
        onItsWay.erase(idx);
    } else if (!delivered) {
        onItsWay.insert(idx);
    } else if (onItsWay.erase(idx) > 0) {
        airLocal->noteDelivered(f->getPublicKey(), item.getTimestamp().toMSecsSinceEpoch(),
                                QDateTime::currentMSecsSinceEpoch());
    }
}

void ChatForm::sendPendingReactions()
{
    const quint32 now = static_cast<quint32>(QDateTime::currentSecsSinceEpoch());
    for (auto it = pendingReactions.begin(); it != pendingReactions.end();) {
        const QByteArray packet =
            Air::friendReactionPacket(it->anchor, it->id, now, it->emoji, !it->emoji.isEmpty());
        if (!packet.isEmpty() && !core.sendFriendLosslessPacket(f->getId(), packet)) {
            // Offline: the others would not go either.
            return;
        }
        it = pendingReactions.erase(it);
    }
}

GenericChatForm::ReplyAuthor ChatForm::replyAuthorOf(const ChatLogItem& item) const
{
    ReplyAuthor author;
    if (item.getSender() == core.getSelfPublicKey()) {
        author.self = true;
        author.key = core.getSelfPublicKey();
        author.name = core.getUsername();
        return author;
    }
    // The name the person gave themselves, which the others know too, not the one this device
    // gives them (iOS sends the same). KHANDAQ (names, 30.11.2026): cleaned, and never the
    // fallback label, which is only shown (NAMES.md §5.2): no name goes as none.
    author.key = f->getPublicKey();
    author.name = Names::cleanIncomingName(f->rawNameForStorage());
    return author;
}

bool ChatForm::editLastQueued()
{
    // Up in an empty field takes back the newest message still waiting in the tray.
    if (!queueLog || Status::isOnline(f->getStatus())) {
        return false;
    }
    const QVector<ChatHistory::QueuedMessage> queue = queueLog->queuedMessages();
    for (int i = queue.size() - 1; i >= 0; --i) {
        if (!queue[i].failed) {
            editQueued(queue[i].outboxId);
            return true;
        }
    }
    return false;
}

void ChatForm::callUpdateFriendActivity()
{
    emit updateFriendActivity(*f);
}

void ChatForm::updateFriendActivityForFile(const ToxFile& file)
{
    if (file.friendId != f->getId()) {
        return;
    }
    emit updateFriendActivity(*f);
}

void ChatForm::onExtensionSupportChanged(ExtensionSet extensions)
{
    headWidget->updateExtensionSupport(extensions);
}

void ChatForm::onTextEditChanged()
{
    // KHANDAQ (task 28): an edit of a sent message is no typing, as on iOS.
    if (!settings.getTypingNotification() || isEditing()) {
        stopTyping();
        return;
    }
    // KHANDAQ (parity 28.11.2026): from the start of the field to its first word, not all of it.
    bool isTypingNow = !msgEdit->isBlank();
    if (isTyping != isTypingNow) {
        core.sendTyping(f->getId(), isTypingNow);
        isTyping = isTypingNow;
    }
    // KHANDAQ (task 28): typing ends a while after the last change of the field, not the first, so
    // that it does not drop every few seconds while the person goes on typing.
    if (isTypingNow) {
        typingTimer.start(TYPING_NOTIFICATION_DURATION);
    } else {
        typingTimer.stop();
    }
}

void ChatForm::stopTyping()
{
    typingTimer.stop();
    if (isTyping) {
        isTyping = false;
        core.sendTyping(f->getId(), false);
    }
}

void ChatForm::onAttachClicked()
{
    const QStringList paths = QFileDialog::getOpenFileNames(window(), tr("Send a file"),
                                                            QDir::homePath(), QString(), nullptr);
    askToSendFiles(paths);
}

void ChatForm::onPasteFiles(const QStringList& paths)
{
    askToSendFiles(paths);
}

void ChatForm::askToSendFiles(const QStringList& paths)
{
    if (!Status::isOnline(f->getStatus())) {
        // Nothing would go: sendLocalFiles says why for all of them, and sends none.
        sendLocalFiles(paths);
        return;
    }
    offerFiles(paths);
}

void ChatForm::sendPreparedFiles(const QStringList& paths)
{
    sendLocalFiles(paths);
}

QString ChatForm::voiceRefusal() const
{
    // A Tox file goes only while both are online (sendLocalFiles): a note is not recorded for
    // nothing.
    if (Status::isOnline(f->getStatus())) {
        return QString();
    }
    return AirStrings::text(AirText::VoiceOffline)
        .arg(Names::isolate(Air::shortName(f->getDisplayedName())));
}

void ChatForm::sendLocalFiles(const QStringList& paths)
{
    sendFilesAsChosen(paths, QString(), false);
}

void ChatForm::sendWordsAfterFile(bool isAction, const QString& words, const QString& path)
{
    // A file that was refused, or is not this Send's, leaves the words to go at once.
    if (!wordsAfterFiles.hold(path, isAction, words)) {
        messageDispatcher.sendMessage(isAction, words);
        return;
    }
    wordsAfterWait.start();
}

void ChatForm::sendWordsOfEnteredFiles()
{
    QStringList entered;
    for (auto it = offeredNotEntered.cbegin(); it != offeredNotEntered.cend(); ++it) {
        // The entry of a file just offered stands among the last ones of the log.
        constexpr int lookBack = 100;
        int looked = 0;
        for (ChatLogIdx idx = chatLog.getNextIdx(); idx > chatLog.getFirstIdx() && looked < lookBack; ++looked) {
            idx = idx - 1;
            const ChatLogItem& item = chatLog.at(idx);
            if (item.getContentType() == ChatLogItem::ContentType::fileTransfer
                && item.getContentAsFile().file.resumeFileId == it.value()) {
                entered.append(it.key());
                break;
            }
        }
    }
    for (const QString& path : entered) {
        offeredNotEntered.remove(path);
        sendWaitedWords(wordsAfterFiles.started(path));
    }
}

void ChatForm::sendWaitedWords(const QVector<Air::WordsAfterFile::Words>& words)
{
    if (!wordsAfterFiles.waiting()) {
        // Nothing waits for an entry any more: the offers awaited are of no words.
        wordsAfterWait.stop();
        offeredNotEntered.clear();
    }
    for (const Air::WordsAfterFile::Words& one : words) {
        if (!one.wireId.isEmpty()) {
            // KHANDAQ (inbox #171): the line of a forwarded file, under the tag of its line.
            messageDispatcher.sendAlbumCaption(one.text, one.wireId, one.fileId);
        } else {
            messageDispatcher.sendMessage(one.isAction, one.text);
        }
    }
}

void ChatForm::sendPreparedAlbum(const QStringList& paths, const QString& caption, bool asAlbum)
{
    sendFilesAsChosen(paths, caption, asAlbum);
}

void ChatForm::sendForwardedWithLine(const QStringList& paths, const QString& line, bool asAlbum)
{
    sendFilesAsChosen(paths, line, asAlbum, QByteArray(), true);
}

void ChatForm::sendCircle(const QString& path, const QByteArray& tag)
{
    sendFilesAsChosen(QStringList{path}, QString(), false, tag);
}

bool ChatForm::offersCircles() const
{
    return true;
}

void ChatForm::sendFilesAsChosen(const QStringList& paths, const QString& caption, bool asAlbum,
                                 const QByteArray& fileId, bool forwardLine)
{
    if (paths.isEmpty()) {
        return;
    }

    // KHANDAQ (MED-07): only the files of this Send may hold its words back (sendWordsAfterFile).
    wordsAfterFiles.newSend();
    // Every refusal is said, in one dialog for all the files chosen.
    const QLocale locale = interfaceLocale();
    const QString person = Air::shortName(f->getDisplayedName());
    QStringList refusals;
    // KHANDAQ (30.11.2026): the files that pass go after the checks of all of them, so that an
    // album is made of those that go (DESIGN-media-albums.md 2.5).
    struct Going
    {
        QString path;
        QString name;
        qint64 size;
    };
    QVector<Going> going;
    for (const QString& path : paths) {
        QFile file(path);
        const QString fileName = sendNameOf(path);
        if (!file.exists() || !file.open(QIODevice::ReadOnly) || file.isSequential()) {
            refusals.append(AirStrings::text(AirText::FileUnreadable).arg(Names::isolate(fileName)));
            continue;
        }
        file.close();

        const qint64 filesize = file.size();
        if (filesize <= 0) {
            refusals.append(AirStrings::text(AirText::FileEmpty).arg(Names::isolate(fileName)));
            continue;
        }
        if (static_cast<quint64>(filesize) > KHANDAQ_MAX_FILE_TRANSFER_BYTES) {
            refusals.append(
                AirStrings::fileTooLargeText(fileName, filesize, Air::fileLimitShownBytes, locale));
            continue;
        }
        if (!Status::isOnline(f->getStatus())) {
            // A Tox file goes only while both are online, and this client keeps no queue of files:
            // the transfer would break at once. KHANDAQ (UX-1, 03.12.2026): while our own node is
            // not online, the person's presence is not known: its state is the reason. One that
            // toxcore takes while it still counts them online waits for them (CoreFile).
            const Air::NetworkState self =
                airSource ? airSource->networkState() : Air::NetworkState::Direct;
            refusals.append(Air::nodeOnline(self)
                                ? AirStrings::text(AirText::FileOffline).arg(Names::isolate(person))
                                : AirStrings::networkTitle(self));
            going.clear();
            break;
        }
        going.append({path, fileName, filesize});
    }

    QStringList names;
    for (const Going& file : going) {
        names.append(file.name);
    }
    Air::Album::Plan album = asAlbum ? Air::Album::plan(names, caption) : Air::Album::Plan();
    const bool grouped = album.itemIds.size() == going.size() && !going.isEmpty();
    // KHANDAQ (inbox #171, DESIGN-forward-multi.md 5.1): a forward with its line: an album under
    // tags that say so, its caption its line; a file alone under the forward tag of a new forward
    // id, its line after it under the tag of the line.
    QByteArray lineId;
    QByteArray alone = going.size() == 1 ? fileId : QByteArray();
    if (forwardLine && grouped) {
        for (QByteArray& item : album.itemIds) {
            item = Air::FileLine::forwardedAlbum(item);
        }
        album.captionId = Air::FileLine::forwardedAlbum(album.captionId);
    } else if (forwardLine && going.size() == 1) {
        const QByteArray forwardId = Air::FileLine::newForwardId();
        alone = Air::FileLine::makeTag(forwardId, Air::FileLine::fileIndex);
        lineId = Air::FileLine::makeTag(forwardId, Air::FileLine::lineIndex);
    }
    // KHANDAQ (28.11.2026): the reply that waits goes with the first file that goes.
    QString replyHeader = fileReplyHeader();
    bool sentAny = false;
    for (int i = 0; i < going.size(); ++i) {
        const Going& file = going.at(i);
        // KHANDAQ (MED-07): the words of the Send may wait for this offer (sendWordsAfterFile).
        wordsAfterFiles.offered(file.path);
        core.getCoreFile()->sendFile(f->getId(), grouped ? album.names.at(i) : file.name,
                                     file.path, file.size,
                                     grouped ? album.itemIds.at(i) : alone, replyHeader);
        sentAny = true;
        if (!replyHeader.isEmpty()) {
            replyHeader.clear();
            fileReplySent();
        }
    }
    const QString words = caption.trimmed();
    if (sentAny && !words.isEmpty()) {
        if (grouped && !album.captionId.isEmpty()) {
            messageDispatcher.sendAlbumCaption(words, album.captionId, album.itemIds.last());
        } else if (!lineId.isEmpty()) {
            // The line of a forwarded file, by the tag of its line as its msgV3 id. KHANDAQ (the
            // pass by hand of 15.12.2026): after the entry of its file, as the words of a Send are
            // (sendWordsAfterFile), so that it stands under the picture as its caption, here and
            // on the person's device: it went before the file's offer, and stood over it.
            Air::WordsAfterFile::Words line;
            line.text = words;
            line.wireId = lineId;
            line.fileId = alone;
            if (wordsAfterFiles.hold(going.last().path, line)) {
                wordsAfterWait.start();
            } else {
                messageDispatcher.sendAlbumCaption(words, lineId, alone);
            }
        } else {
            // KHANDAQ (MED-07): after the entry of the last file, which they caption.
            sendWordsAfterFile(false, words, going.last().path);
        }
    }
    // KHANDAQ (sounds, 29.11.2026): the files chosen at once are one send.
    if (sentAny) {
        personSent();
    }
    sayFilesNotSent(refusals);
}

void ChatForm::onAvInvite(uint32_t friendId, bool video)
{
    if (friendId != f->getId()) {
        return;
    }

    // Their call ends a wait for them, and a voice note that plays.
    setWaitingToCall(false);
    AirVoicePlayer::instance().stop();
    callIncoming = true;
    lastCallIsVideo = video;
    callBand->setPhase(AirCallBand::Phase::Incoming, Air::shortName(f->getDisplayedName()), video);
    updateCallButtons();

    auto testedFlag = video ? Settings::AutoAcceptCall::Video : Settings::AutoAcceptCall::Audio;
    // AutoAcceptCall is set for this friend
    if (settings.getAutoAcceptCall(f->getPublicKey()).testFlag(testedFlag)) {
        qDebug() << "automatic call answer";
        answerIncoming(video);
    } else {
        emit incomingNotification(friendId);
    }
}

void ChatForm::onAvStart(uint32_t friendId, bool video)
{
    if (friendId != f->getId()) {
        return;
    }

    if (video) {
        showNetcam();
    } else {
        hideNetcam();
    }

    emit stopNotification();
    emit callConnectedNotification();
    startCounter();
    // KHANDAQ (CALL-04, 13.12.2026): what the small window of the call shows of it.
    CoreAV* const av = core.getAv();
    callBand->setVideo(video, av->isCallCameraOff(friendId));
    callBand->setRemoteVideo(video ? av->getVideoSourceFromCall(static_cast<int>(friendId)) : nullptr);
    callBand->setPhase(AirCallBand::Phase::Active, Air::shortName(f->getDisplayedName()));
    updateCallButtons();
}

void ChatForm::onAvEnd(uint32_t friendId, bool error)
{
    if (friendId != f->getId()) {
        return;
    }

    // Fixes an OS X bug with ending a call while in full screen
    if (netcam && netcam->isFullScreen()) {
        netcam->showNormal();
    }

    // One entry says how the call went: its length once answered, else missed or no answer.
    const bool answered = callDurationTimer != nullptr;
    const AirCallBand::Phase phase = callBand->phase();
    emit stopNotification();
    emit endCallNotification(answered, phase == AirCallBand::Phase::Outgoing);
    if (answered || phase == AirCallBand::Phase::Incoming || phase == AirCallBand::Phase::Outgoing) {
        recordCall(answered, error);
    }
    stopCounter();
    callBand->setVideo(false, false);
    callBand->setRemoteVideo(nullptr);
    callBand->setPhase(AirCallBand::Phase::None);
    updateCallButtons();
    hideNetcam();
}

void ChatForm::onRejectCallTriggered()
{
    // The main window ends the call; its end writes the missed call.
    emit rejectCall(f->getId());
}

void ChatForm::onCallTriggered()
{
    CoreAV* av = core.getAv();
    if (av->isCallStarted(f)) {
        av->cancelCall(f->getId());
        return;
    }
    requestCall(false);
}

void ChatForm::onVideoCallTriggered()
{
    CoreAV* av = core.getAv();
    if (av->isCallStarted(f)) {
        // End in the video view; a call that is on cannot take video in this version.
        if (av->isCallVideoEnabled(f)) {
            av->cancelCall(f->getId());
        }
        return;
    }
    requestCall(true);
}

void ChatForm::requestCall(bool video)
{
    if (waitingToCall) {
        return;
    }
    checkCallAccess(video, [this](bool withVideo) {
        if (Status::isOnline(f->getStatus())) {
            placeCall(withVideo);
        } else {
            askToWait(withVideo);
        }
    });
}

void ChatForm::checkCallAccess(bool video, std::function<void(bool video)> proceed)
{
    using MediaAccess::Device;
    const QPointer<ChatForm> self(this);
    MediaAccess::ask(Device::Microphone, this, [self, video, proceed](bool granted) {
        // One read of the guard: the form is either gone or here for the whole answer.
        ChatForm* const form = self.data();
        if (!form) {
            return;
        }
        if (!granted) {
            form->explainMicrophone();
            return;
        }
        if (!video) {
            proceed(false);
            return;
        }
        MediaAccess::ask(Device::Camera, form, [self, proceed](bool cameraGranted) {
            ChatForm* const still = self.data();
            if (!still) {
                return;
            }
            if (cameraGranted) {
                proceed(true);
            } else {
                still->explainCamera(proceed);
            }
        });
    });
}

void ChatForm::explainMicrophone()
{
    AirDialog::confirm(this, AirStrings::text(AirText::CallMicTitle),
                       AirStrings::text(AirText::CallMicMessage),
                       AirStrings::text(AirText::CallOpenSettings), AirDialog::Verb::Ink,
                       [] { MediaAccess::openSettings(MediaAccess::Device::Microphone); });
}

void ChatForm::explainCamera(std::function<void(bool video)> proceed)
{
    // The call can go with sound alone; the settings are the other way out.
    AirDialog* const dialog = AirDialog::confirm(this, AirStrings::text(AirText::CallCameraTitle),
                                                 AirStrings::text(AirText::CallCameraMessage),
                                                 AirStrings::text(AirText::CallAudioOnly),
                                                 AirDialog::Verb::Ink, [proceed] { proceed(false); });
    if (dialog) {
        dialog->addChoice(AirStrings::text(AirText::CallOpenSettings),
                          [] { MediaAccess::openSettings(MediaAccess::Device::Camera); });
    }
}

void ChatForm::placeCall(bool video)
{
    CoreAV* const av = core.getAv();
    if (av->isCallStarted(f)) {
        return;
    }
    AirVoicePlayer::instance().stop();
    CoreAV::CallError error;
    if (!av->startCall(f->getId(), video, &error)) {
        if (error.kind == CoreAV::CallError::Kind::Offline) {
            // toxav knew before the list did: the same offer as for someone shown offline.
            askToWait(video);
        } else {
            // KHANDAQ (sounds, 29.11.2026): our call failed, which call_ended says as well.
            emit endCallNotification(false, true);
            showCallFailure(this, false, error, Air::shortName(f->getDisplayedName()));
        }
        updateCallButtons();
        return;
    }
    callIncoming = false;
    callBand->setPhase(AirCallBand::Phase::Outgoing, Air::shortName(f->getDisplayedName()));
    updateCallButtons();
    emit outgoingNotification();
    emit updateFriendActivity(*f);
    emit callPlaced();
}

void ChatForm::askToWait(bool video)
{
    const QPointer<ChatForm> self(this);
    const QString person = Air::shortName(f->getDisplayedName());
    // KHANDAQ (NOT-03): the words say a signal goes to their phone when one can, as on the phones.
    AirDialog::confirm(this, AirStrings::text(AirText::CallOfflineTitle).arg(Names::isolate(person)),
                       AirStrings::text(wakesPhone() ? AirText::CallOfflineWaitWake : AirText::CallOfflineWait),
                       AirStrings::text(AirText::CallWaitAction), AirDialog::Verb::Ink, [self, video] {
                           ChatForm* const form = self.data();
                           if (!form) {
                               return;
                           }
                           // They may have come online while the question was open.
                           if (Status::isOnline(form->f->getStatus())) {
                               form->placeCall(video);
                               return;
                           }
                           form->setWaitingToCall(true);
                           form->waitingVideo = video;
                           form->callBand->setWakeNote(form->wakesPhone());
                           form->callBand->setPhase(AirCallBand::Phase::Waiting,
                                                    Air::shortName(form->f->getDisplayedName()));
                           form->updateCallButtons();
                       });
}

void ChatForm::cancelWaiting()
{
    setWaitingToCall(false);
    if (callBand->phase() == AirCallBand::Phase::Waiting) {
        callBand->setPhase(AirCallBand::Phase::None);
    }
    updateCallButtons();
}

void ChatForm::setWaitingToCall(bool waiting)
{
    if (waiting == waitingToCall) {
        return;
    }
    waitingToCall = waiting;
    waitingSinceMs = waiting ? QDateTime::currentMSecsSinceEpoch() : 0;
    emit callWaitChanged();
}

qint64 ChatForm::callWaitSinceMs() const
{
    return waitingToCall ? waitingSinceMs : 0;
}

void ChatForm::setCanWakePhone(std::function<bool()> canWake)
{
    canWakePhone = std::move(canWake);
    refreshQueue();
}

void ChatForm::wakePhoneChanged()
{
    refreshQueue();
    if (callBand->phase() == AirCallBand::Phase::Waiting) {
        callBand->setWakeNote(wakesPhone());
    }
}

bool ChatForm::wakesPhone() const
{
    return canWakePhone && canWakePhone();
}

void ChatForm::answerIncoming(bool video)
{
    const QPointer<ChatForm> self(this);
    // Only a call of theirs that still rings is answered.
    MediaAccess::ask(MediaAccess::Device::Microphone, this, [self, video](bool granted) {
        ChatForm* const form = self.data();
        if (!form || !form->stillRinging()) {
            return;
        }
        if (!granted) {
            // Without the microphone the call would go on in silence: it is
            // declined, and the dialog says why.
            form->onRejectCallTriggered();
            form->explainMicrophone();
            return;
        }
        if (!video) {
            form->finishAnswer(false);
            return;
        }
        MediaAccess::ask(MediaAccess::Device::Camera, form, [self](bool cameraGranted) {
            ChatForm* const still = self.data();
            if (!still || !still->stillRinging()) {
                return;
            }
            if (cameraGranted) {
                still->finishAnswer(true);
                return;
            }
            still->explainCamera([self](bool) {
                ChatForm* const answering = self.data();
                if (answering && answering->stillRinging()) {
                    answering->finishAnswer(false);
                }
            });
        });
    });
}

bool ChatForm::stillRinging() const
{
    CoreAV* const av = core.getAv();
    return callBand->phase() == AirCallBand::Phase::Incoming && av->isCallStarted(f)
           && !av->isCallActive(f);
}

void ChatForm::finishAnswer(bool video)
{
    const uint32_t friendId = f->getId();
    emit stopNotification();
    emit acceptCall(friendId);

    CoreAV* const av = core.getAv();
    CoreAV::CallError error;
    if (!av->answerCall(friendId, video, &error)) {
        // Nothing was answered: the call stays a missed one, and the dialog says why.
        recordCall(false, false);
        callBand->setPhase(AirCallBand::Phase::None);
        stopCounter();
        hideNetcam();
        updateCallButtons();
        showCallFailure(this, true, error, Air::shortName(f->getDisplayedName()));
        return;
    }

    onAvStart(friendId, av->isCallVideoEnabled(f));
}

void ChatForm::recordCall(bool answered, bool error)
{
    const QString name = f->getDisplayedName();
    if (answered) {
        const qint64 seconds = timeElapsed.elapsed() / 1000;
        addSystemInfoMessage(QDateTime::currentDateTime(),
                             error ? SystemMessageType::unexpectedCallEnd : SystemMessageType::callEnd,
                             Air::answeredCallArgs(name, seconds,
                                                   secondsToDHMS(static_cast<quint32>(seconds)),
                                                   callIncoming ? Air::Caller::Them
                                                                : Air::Caller::Us));
    } else {
        addSystemInfoMessage(QDateTime::currentDateTime(),
                             callIncoming ? SystemMessageType::incomingCall
                                          : SystemMessageType::outgoingCall,
                             Air::unansweredCallArgs(name));
    }
}

void ChatForm::updateCallButtons()
{
    CoreAV* av = core.getAv();
    const bool audio = av->isCallActive(f);
    const bool video = av->isCallVideoEnabled(f);
    const bool online = Status::isOnline(f->getStatus());
    headWidget->updateCallButtons(online, audio, video);
    // While the band is up it holds the buttons of the call.
    headWidget->setCallsBusy(callBand->phase() != AirCallBand::Phase::None);
    updateMuteMicButton();
    updateMuteVolButton();
}

void ChatForm::onMicMuteToggle()
{
    CoreAV* av = core.getAv();
    av->toggleMuteCallInput(f);
    updateMuteMicButton();
}

void ChatForm::onVolMuteToggle()
{
    CoreAV* av = core.getAv();
    av->toggleMuteCallOutput(f);
    updateMuteVolButton();
}

void ChatForm::onCameraToggle()
{
    CoreAV* av = core.getAv();
    av->setCallCameraOff(f->getId(), !av->isCallCameraOff(f->getId()));
    updateCameraButton();
}

void ChatForm::onFriendStatusChanged(const ToxPk& friendPk, Status::Status status)
{
    // Disable call buttons if friend is offline
    assert(friendPk == f->getPublicKey());
    std::ignore = friendPk;
    // The friend holds the new status too.
    std::ignore = status;

    const bool online = Status::isOnline(f->getStatus());
    if (!online) {
        // Hide the "is typing" message when a friend goes offline
        setFriendTyping(false);
    }

    updateCallButtons();
    // Our waiting messages leave the tray for the transcript when the person comes online, and
    // go back into it when they leave.
    chatWidget->setPersonOnline(personReachable());
    refreshQueue();
    refreshHead();

    // KHANDAQ (0.2.63): our reactions that waited for them go; KHANDAQ (28.11.2026): our edits too.
    if (online) {
        sendPendingReactions();
        sendPendingEdits();
    }

    // Wait and call: the call starts by itself once they are online.
    if (online && waitingToCall) {
        setWaitingToCall(false);
        callBand->setPhase(AirCallBand::Phase::None);
        placeCall(waitingVideo);
    }
    // KHANDAQ (task 19C, SET-09): a status change says itself in the head of the chat and in the
    // list, as on the phones; the chat gets no line for it any more.
}

void ChatForm::onFriendTypingChanged(quint32 friendId, bool isTyping_)
{
    if (friendId == f->getId()) {
        setFriendTyping(isTyping_);
    }
}

void ChatForm::onFriendNameChanged(const QString& name)
{
    if (sender() == f) {
        setName(name);
    }
}

void ChatForm::onStatusMessage(const QString& message)
{
    if (sender() == f) {
        setStatusMessage(message);
    }
}

void ChatForm::onAvatarChanged(const ToxPk& friendPk, const QPixmap& pic)
{
    if (friendPk != f->getPublicKey()) {
        return;
    }

    // The tile shows a photo the person set, never a generated picture; read it once saved.
    std::ignore = pic;
    QTimer::singleShot(0, this, &ChatForm::refreshPhoto);
}

std::unique_ptr<NetCamView> ChatForm::createNetcam()
{
    qDebug() << "creating netcam";
    uint32_t friendId = f->getId();
    std::unique_ptr<NetCamView> view = std::unique_ptr<NetCamView>(
        new NetCamView(f->getPublicKey(), cameraSource, settings, style, profile, this));
    CoreAV* av = core.getAv();
    VideoSource* source = av->getVideoSourceFromCall(friendId);
    view->show(source, f->getDisplayedName());
    connect(view.get(), &NetCamView::videoCallEnd, this, &ChatForm::onVideoCallTriggered);
    connect(view.get(), &NetCamView::volMuteToggle, this, &ChatForm::onVolMuteToggle);
    connect(view.get(), &NetCamView::micMuteToggle, this, &ChatForm::onMicMuteToggle);
    connect(view.get(), &NetCamView::cameraToggle, this, &ChatForm::onCameraToggle);
    view->updateCameraButton(av->isCallCameraOff(friendId));
    return view;
}

void ChatForm::dragEnterEvent(QDragEnterEvent* ev)
{
    if (ev->mimeData()->hasUrls()) {
        ev->acceptProposedAction();
    }
}

void ChatForm::dropEvent(QDropEvent* ev)
{
    if (!ev->mimeData()->hasUrls()) {
        return;
    }

    QStringList paths;
    QStringList addresses;
    for (const QUrl& url : ev->mimeData()->urls()) {
        if (url.isValid() && !url.isLocalFile()) {
            // KHANDAQ (beta ideas 2026-11-20): a web address goes into the field, sent with Enter
            // like anything typed there; it used to go at once, as a message of its own.
            addresses.append(url.toString());
            continue;
        }

        // The path of the URL first, then its local file, as either may name the file.
        QString path = QFileInfo(url.path()).absoluteFilePath();
        if (!QFileInfo::exists(path)) {
            path = QFileInfo(url.toLocalFile()).absoluteFilePath();
        }
        paths.append(path);
    }
    putAddressesInField(addresses);
    // A dropped file goes the way of a chosen one: listed first, with the same refusals in words.
    if (!paths.isEmpty()) {
        askToSendFiles(paths);
    }
}

void ChatForm::showDossier()
{
    if (!dossier->isOpen()) {
        toggleDossier();
    }
}

void ChatForm::beginRename()
{
    if (dossier) {
        dossier->close();
    }
    headWidget->beginRename();
}

void ChatForm::clearChatArea()
{
    GenericChatForm::clearChatArea(/* confirm = */ false, /* inform = */ true);
}

void ChatForm::onScreenshotClicked()
{
    doScreenshot();
    // Give the window manager a moment to open the fullscreen grabber window
    QTimer::singleShot(SCREENSHOT_GRABBER_OPENING_DELAY, this, SLOT(hideFileMenu()));
}

void ChatForm::doScreenshot()
{
    // note: grabber is self-managed and will destroy itself when done
    ScreenshotGrabber* grabber = new ScreenshotGrabber;
    connect(grabber, &ScreenshotGrabber::screenshotTaken, this, &ChatForm::previewImage);
    grabber->showGrabber();
}

void ChatForm::updateMuteMicButton()
{
    const CoreAV* av = core.getAv();
    bool active = av->isCallActive(f);
    bool inputMuted = av->isCallInputMuted(f);
    headWidget->updateMuteMicButton(active, inputMuted);
    callBand->setMuted(inputMuted, av->isCallOutputMuted(f));
    if (netcam) {
        netcam->updateMuteMicButton(inputMuted);
    }
}

void ChatForm::updateMuteVolButton()
{
    const CoreAV* av = core.getAv();
    bool active = av->isCallActive(f);
    bool outputMuted = av->isCallOutputMuted(f);
    headWidget->updateMuteVolButton(active, outputMuted);
    callBand->setMuted(av->isCallInputMuted(f), outputMuted);
    if (netcam) {
        netcam->updateMuteVolButton(outputMuted);
    }
}

void ChatForm::updateCameraButton()
{
    const CoreAV* const av = core.getAv();
    const bool off = av->isCallCameraOff(f->getId());
    if (netcam) {
        netcam->updateCameraButton(off);
    }
    // KHANDAQ (CALL-04, 13.12.2026): and the switch of the small window of the call.
    callBand->setVideo(av->isCallVideoEnabled(f), off);
}

void ChatForm::startCounter()
{
    if (callDurationTimer) {
        return;
    }
    callDurationTimer = new QTimer();
    connect(callDurationTimer, &QTimer::timeout, this, &ChatForm::onUpdateTime);
    callDurationTimer->start(1000);
    timeElapsed.start();
    callBand->setSeconds(0);
    if (netcam) {
        netcam->setSeconds(0);
    }
}

void ChatForm::stopCounter()
{
    if (!callDurationTimer) {
        return;
    }
    callDurationTimer->stop();
    delete callDurationTimer;
    callDurationTimer = nullptr;
}

void ChatForm::onUpdateTime()
{
    const qint64 seconds = timeElapsed.elapsed() / 1000;
    callBand->setSeconds(seconds);
    if (netcam) {
        // KHANDAQ (calls stage, 26.11): the time in the head of the stage in full screen.
        netcam->setSeconds(seconds);
    }
}

void ChatForm::setFriendTyping(bool isTyping_)
{
    // "typing" replaces the presence words in the head instead of a line in the transcript.
    if (friendTyping == isTyping_) {
        return;
    }
    friendTyping = isTyping_;
    refreshHead();
}

void ChatForm::show(ContentLayout* contentLayout_)
{
    GenericChatForm::show(contentLayout_);
}

void ChatForm::reloadTheme()
{
    GenericChatForm::reloadTheme();
}

void ChatForm::showEvent(QShowEvent* event)
{
    GenericChatForm::showEvent(event);
    // KHANDAQ (inbox #81): the groups were not followed while the conversation was hidden.
    headLater.start();
    headTicker.start();
}

void ChatForm::hideEvent(QHideEvent* event)
{
    // KHANDAQ (power, 01.12.2026): the ages in the head change with the clock only for whoever sees
    // them; every chat's ticked twice a minute. What changes by itself still comes (headLater).
    headTicker.stop();
    // KHANDAQ (task 28): another chat opened ends our typing here at once; a window minimized (a
    // hide of the system) leaves it to the field and its timer.
    if (!event->spontaneous()) {
        stopTyping();
    }
    GenericChatForm::hideEvent(event);
}

void ChatForm::retranslateUi()
{
    // A person who gave no name is called in the new language ("Contact #A1B2C3"); before, the
    // head kept the label of the language the profile opened in, and its tile's initial with it.
    refreshName();
    refreshHead();
    refreshQueue();
    refreshCounter();

    updateMuteMicButton();
    updateMuteVolButton();

    if (netcam) {
        // KHANDAQ (calls stage, 26.11): true while the messages are hidden, as onSplitterMoved
        // says it; the visibility of the chat said the opposite and flipped the switch.
        netcam->setShowMessages(bodySplitter->sizes()[1] == 0);
    }
}

void ChatForm::showNetcam()
{
    if (!netcam) {
        netcam = createNetcam();
        // KHANDAQ (calls stage, 26.11): the head of the stage in full screen starts with the time
        // and the link the conversation's head has.
        if (callDurationTimer) {
            netcam->setSeconds(timeElapsed.elapsed() / 1000);
        }
        refreshHead();
    }

    connect(netcam.get(), &NetCamView::showMessageClicked, this,
            &ChatForm::onShowMessagesClicked);

    bodySplitter->insertWidget(0, netcam.get());
    bodySplitter->setCollapsible(0, false);

    QSize minSize = netcam->getSurfaceMinSize();
    ContentDialog* current = contentDialogManager.current();
    if (current) {
        current->onVideoShow(minSize);
    }
}

void ChatForm::hideNetcam()
{
    if (!netcam) {
        return;
    }

    ContentDialog* current = contentDialogManager.current();
    if (current) {
        current->onVideoHide();
    }

    netcam->close();
    netcam->hide();
    netcam.reset();
}

void ChatForm::onSplitterMoved(int pos, int index)
{
    std::ignore = pos;
    std::ignore = index;
    if (netcam) {
        netcam->setShowMessages(bodySplitter->sizes()[1] == 0);
    }
}

void ChatForm::onShowMessagesClicked()
{
    if (netcam) {
        if (bodySplitter->sizes()[1] == 0) {
            bodySplitter->setSizes({1, 1});
        }
        else {
            bodySplitter->setSizes({1, 0});
        }

        onSplitterMoved(0, 0);
    }
}
