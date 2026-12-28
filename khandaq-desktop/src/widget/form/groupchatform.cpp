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

#include "groupchatform.h"

#include "tabcompleter.h"
#include "src/core/core.h"
#include "src/core/coreav.h"
#include "src/core/groupid.h"
#include "src/chatlog/chatwidget.h"
#include "src/chatlog/content/text.h"
#include "src/model/chathistory.h"
#include "src/model/friend.h"
#include "src/friendlist.h"
#include "src/model/group.h"
#include "src/model/names/namerules.h"
#include "src/model/status.h"
#include "src/model/air/airalbum.h"
#include "src/model/air/airfileline.h"
#include "src/model/air/airautodeletepeople.h"
#include "src/model/air/aircommunity.h"
#include "src/model/air/airconversation.h"
#include "src/model/air/airgroup.h"
#include "src/model/air/airgrouphiddenlist.h"
#include "src/model/air/airlargefiles.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airmemberproof.h"
#include "src/model/air/airmention.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airmodel.h"
#include "src/model/air/airpushpreview.h"
#include "src/model/air/airpreferences.h"
#include "src/model/air/airreplyheads.h"
#include "src/model/air/airsystemrow.h"
#include "src/model/groupmessagedispatcher.h"
#include "src/widget/air/airattachmentspanel.h"
#include "src/widget/air/airautodeletemenu.h"
#include "src/widget/air/aircommunitycard.h"
#include "src/widget/air/aircomposer.h"
#include "src/widget/air/airgroupdossier.h"
#include "src/widget/air/airgroupviews.h"
#include "src/widget/air/airlocal.h"
#include "src/widget/air/airmediaparts.h"
#include "src/widget/air/airmutemenu.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airsource.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwallpaperpage.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/chatformheader.h"
#include "src/widget/form/chatform.h"
#include "src/widget/groupwidget.h"
#include "src/widget/style.h"
#include "src/widget/tool/chatquotepreview.h"
#include "src/widget/tool/imessageboxmanager.h"
#include "src/widget/translator.h"
#include "src/persistence/igroupsettings.h"
#include "src/persistence/settings.h"

#include <QAbstractButton>
#include <QApplication>
#include <QBuffer>
#include <QClipboard>
#include <QCursor>
#include <QDesktopServices>
#include <QDir>
#include <QDragEnterEvent>
#include <QFileDialog>
#include <QFileInfo>
#include <QHash>
#include <QImageReader>
#include <QMenu>
#include <QMessageBox>
#include <QMimeData>
#include <QStyle>
#include <QTextBlock>
#include <QTextCursor>
#include <QTimer>
#include <QToolButton>
#include <QPushButton>
#include <QUrl>
#include <QVBoxLayout>

#include <algorithm>
#include <tuple>

using AirText = AirStrings::Text;

namespace
{
#include "src/core/khandaqlimits.h"

/** While the conversation shows, presence and the connection are asked again this often. */
constexpr int refreshTickMs = 2000;
/**
 * KHANDAQ (task 19A, 03.12.2026): every this many ticks the members are read in full even when
 * nothing toxcore says changed: what moves with the clock alone (a member who turns old, a leave
 * notice that ends) shows within half a minute, as the core's own look at every group.
 */
constexpr int fullRefreshTicks = 15;

Air::GroupRole airRole(Tox_Group_Role role)
{
    switch (role) {
    case TOX_GROUP_ROLE_FOUNDER:
        return Air::GroupRole::Founder;
    case TOX_GROUP_ROLE_MODERATOR:
        return Air::GroupRole::Moderator;
    case TOX_GROUP_ROLE_OBSERVER:
        return Air::GroupRole::Observer;
    case TOX_GROUP_ROLE_USER:
        break;
    }
    return Air::GroupRole::Member;
}

Tox_Group_Role toxRole(Air::GroupRole role)
{
    switch (role) {
    case Air::GroupRole::Founder:
        return TOX_GROUP_ROLE_FOUNDER;
    case Air::GroupRole::Moderator:
        return TOX_GROUP_ROLE_MODERATOR;
    case Air::GroupRole::Observer:
        return TOX_GROUP_ROLE_OBSERVER;
    case Air::GroupRole::Member:
        break;
    }
    return TOX_GROUP_ROLE_USER;
}

Air::GroupVoice airVoice(Tox_Group_Voice_State voice)
{
    switch (voice) {
    case TOX_GROUP_VOICE_STATE_MODERATOR:
        return Air::GroupVoice::Moderators;
    case TOX_GROUP_VOICE_STATE_FOUNDER:
        return Air::GroupVoice::Founder;
    case TOX_GROUP_VOICE_STATE_ALL:
        break;
    }
    return Air::GroupVoice::All;
}

Tox_Group_Voice_State toxVoice(Air::GroupVoice voice)
{
    switch (voice) {
    case Air::GroupVoice::Moderators:
        return TOX_GROUP_VOICE_STATE_MODERATOR;
    case Air::GroupVoice::Founder:
        return TOX_GROUP_VOICE_STATE_FOUNDER;
    case Air::GroupVoice::All:
        break;
    }
    return TOX_GROUP_VOICE_STATE_ALL;
}

Air::GroupPrivacy airPrivacy(Tox_Group_Privacy_State privacy)
{
    return privacy == TOX_GROUP_PRIVACY_STATE_PRIVATE ? Air::GroupPrivacy::InviteOnly
                                                      : Air::GroupPrivacy::Open;
}
} // namespace

GroupChatForm::GroupChatForm(Core& core_, Group* chatGroup, IChatLog& chatLog_,
    IMessageDispatcher& messageDispatcher_, Settings& settings_, DocumentCache& documentCache_,
        SmileyPack& smileyPack_, Style& style_, IMessageBoxManager& messageBoxManager,
        FriendList& friendList_, GroupList& groupList_)
    : GenericChatForm(core_, chatGroup, chatLog_, messageDispatcher_,
        documentCache_, smileyPack_, settings_, style_, messageBoxManager, friendList_,
        groupList_)
    , core{core_}
    , group(chatGroup)
    , inCall(false)
    , settings(settings_)
    , style{style_}
    , friendList{friendList_}
{
    tabber = new TabCompleter(msgEdit, group);

    fileButton->setEnabled(true);
    fileButton->setProperty("state", "green");
    ChatFormHeader::Mode mode = ChatFormHeader::Mode::None;
    if (group->isAvGroupchat()) {
        mode = ChatFormHeader::Mode::Audio;
        // KHANDAQ (UX-1): Ctrl+P held ends where the keys go elsewhere, as their release does not
        // come back here: another window, the list of chats, a menu, another program.
        connect(qApp, &QApplication::focusChanged, this, [this](QWidget*, QWidget* now) {
            if (pushToTalk.held() && (now == nullptr || !isAncestorOf(now))) {
                setPushToTalk(pushToTalk.stop());
            }
        });
    }

    headWidget->setMode(mode);
    setName(group->getDisplayedName());

    const auto updateTile = [this] {
        headWidget->setTile(group->getDisplayedName(),
                            Air::toneIndex(group->getPersistentId().toString()),
                            AirTile::groupKind(group->getPersistentId().getByteArray()));
    };
    updateTile();
    connect(group, &Chat::displayedNameChanged, this, updateTile);

    // The head (E13): the members and how many are online under the name. The title unfolds the
    // dossier; renaming starts from there.
    headWidget->setDossierEnabled(true);
    headWidget->setNameEditable(false);
    headWidget->setGroupDossier(true);

    msgEdit->setObjectName("group");

    dossier = new AirGroupDossier(this);
    // KHANDAQ (parity MSG-14, 02.12.2026): Attachments lists the files of the group in the order of
    // its transcript, by time, and a file that comes while it is open; one opens as from the
    // transcript, an executable after a question.
    dossier->attachments()->follow(chatLog, true);
    // KHANDAQ (MED-29, docs/CHAT-GALLERY.md): its items go at the ends their auto-delete set, an
    // album says the caption the log reads, and Show in chat brings the message up in the log.
    AirAttachmentsPanel* const gallery = dossier->attachments();
    gallery->setEndOf([this](const QByteArray& fileId) -> qint64 {
        // Read once: GCC sees QPointer read twice as a possible null (-Werror=null-dereference).
        const Air::AutoDelete::People* const people = autoDelete.data();
        const QString groupId = group->getPersistentId().toString();
        return people ? people->expiresOf(Air::fileEntryKey(groupId, fileId)) : 0;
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
    IMessageBoxManager* const messageBoxes = &messageBoxManager;
    connect(dossier, &AirGroupDossier::fileOpenRequested, this,
            [messageBoxes](const QString& path) {
                messageBoxes->confirmExecutableOpen(QFileInfo(path));
            });
    privateThread = new AirPrivateThread(this);
    // KHANDAQ (task 32, docs/COMMUNITY-HINT.md section 1): the card of Khandaq Community, under the
    // pinned bar and over the messages; showCommunityHint decides when it stands.
    communityCard = new AirCommunityCard(chatWidget->parentWidget());
    communityCard->hide();
    // The column holds the pinned bar, then the transcript (setUpMessageMenu).
    transcriptColumn->insertWidget(1, communityCard);
    connect(communityCard, &AirCommunityCard::dismissed, this, [this] {
        if (airLocal) {
            airLocal->dismissCommunityHint();
        }
        showCommunityHint();
    });
    connect(group, &Group::leftChanged, this, &GroupChatForm::showCommunityHint);
    connect(headWidget, &ChatFormHeader::dossierToggled, this, &GroupChatForm::toggleDossier);
    connect(dossier, &AirGroupDossier::openChanged, headWidget, &ChatFormHeader::setDossierOpen);
    connect(dossier, &AirGroupDossier::renameRequested, headWidget, &ChatFormHeader::beginRename);
    // KHANDAQ (task 16, stage 3, part 2): Wallpaper in the dossier opens the group's page; its Back
    // returns to the dossier.
    connect(dossier, &AirGroupDossier::wallpaperRequested, this, [this] {
        openWallpaper([this] {
            if (!dossier->isOpen()) {
                toggleDossier();
            }
        });
    });
    // KHANDAQ (task 16, hand pass 08.12.2026): an open dossier says the wallpaper the group draws now, also after a
    // change made while it stays open (Wallpaper from the group's menu, Settings, Restore default appearance).
    connect(&settings, &Settings::chatWallpaperChanged, this, [this] {
        if (dossier->isOpen()) {
            dossier->setInfo(dossierInfo());
        }
    });
    // KHANDAQ (10.12.2026, docs/SOUNDS.md rule 11): Mute notifications in the dossier opens the
    // menu of the bell, with its times and the group's sound, as the contact's dossier does.
    connect(dossier, &AirGroupDossier::notificationsMenuRequested, this,
            [this](const QPoint& globalPos) {
                if (!airLocal) {
                    return;
                }
                QMenu muteMenu(dossier);
                AirMuteMenu::fill(muteMenu,
                                  AirMuteMenu::Chat{airLocal,
                                                    ToxPk(group->getPersistentId().getByteArray())},
                                  dossier);
                muteMenu.exec(globalPos);
            });
    connect(dossier, &AirGroupDossier::leaveRequested, this, [this](bool keepHistory) {
        emit leaveRequested(group->getPersistentId(), keepHistory);
    });
    connect(dossier, &AirGroupDossier::deleteRequested, this,
            [this] { emit deleteRequested(group->getPersistentId()); });
    connect(dossier, &AirGroupDossier::memberActionRequested, this, &GroupChatForm::applyMemberAction);
    connect(dossier, &AirGroupDossier::writePrivatelyRequested, this,
            [this](const Air::GroupMember& member) {
                // KHANDAQ (GRP-02, docs/GROUP-SETTINGS.md section 7, rule 4): found again by their key.
                if (peerIdOf(member.publicKey) < 0) {
                    tellNotHere(member);
                    refreshMembers();
                    return;
                }
                showPrivate(member.name, member.publicKey);
            });
    connect(dossier, &AirGroupDossier::memberPageRequested, this, &GroupChatForm::openMemberPage);
    // KHANDAQ (26.11.2026): a member to contacts, from their menu or their private messages.
    connect(dossier, &AirGroupDossier::addContactRequested, this,
            [this](const Air::GroupMember& member) {
                emit contactOfferRequested(group->getPersistentId(), ToxPk(member.publicKey));
            });
    connect(dossier, &AirGroupDossier::openContactRequested, this,
            [this](const QString& contactKey) {
                emit contactConversationRequested(ToxPk(contactKey));
            });
    connect(privateThread, &AirPrivateThread::addContactRequested, this,
            [this](const QString& peerKey) {
                emit contactOfferRequested(group->getPersistentId(), ToxPk(peerKey));
            });
    connect(privateThread, &AirPrivateThread::openContactRequested, this,
            [this](const QString& peerKey) {
                const Air::LocalStore::MemberContact contact = contactOf(peerKey);
                if (!contact.isNull()) {
                    emit contactConversationRequested(ToxPk(contact.contactKey));
                }
            });
    connect(dossier, &AirGroupDossier::memberMuteRequested, this,
            [this](const Air::GroupMember& member, bool muted) {
                if (!airLocal || member.publicKey.isEmpty()) {
                    return;
                }
                airLocal->setMuted(ToxPk(member.publicKey), muted);
                AirToast::post(this, AirStrings::text(muted ? AirText::GroupMemberMuted
                                                            : AirText::GroupMemberUnmuted)
                                         .arg(Names::isolate(member.name)));
                refreshMembers();
            });
    connect(dossier, &AirGroupDossier::memberHideRequested, this, &GroupChatForm::setMemberHidden);
    connect(dossier, &AirGroupDossier::inviteRequested, this, &GroupChatForm::inviteContacts);
    connect(dossier, &AirGroupDossier::privacyChangeRequested, this, &GroupChatForm::setPrivacy);
    // KHANDAQ (parity GRP-05): the other settings of the founder.
    connect(dossier, &AirGroupDossier::voiceChangeRequested, this, [this](Air::GroupVoice chosen) {
        tellSetting(core.setGroupVoiceState(static_cast<int>(group->getId()), toxVoice(chosen)));
    });
    connect(dossier, &AirGroupDossier::topicLockChangeRequested, this, [this](bool locked) {
        tellSetting(core.setGroupTopicLock(static_cast<int>(group->getId()),
                                           locked ? TOX_GROUP_TOPIC_LOCK_ENABLED
                                                  : TOX_GROUP_TOPIC_LOCK_DISABLED));
    });
    connect(dossier, &AirGroupDossier::passwordChangeRequested, this,
            [this](const QString& password) {
                tellSetting(core.setGroupPassword(static_cast<int>(group->getId()), password),
                            AirStrings::text(password.isEmpty() ? AirText::YouPasswordRemoved
                                                                : AirText::GroupSettingSaved));
            });
    connect(dossier, &AirGroupDossier::peerLimitChangeRequested, this, [this](int limit) {
        tellSetting(core.setGroupPeerLimit(static_cast<int>(group->getId()), limit),
                    AirStrings::text(AirText::GroupSettingSaved));
    });
    // KHANDAQ (inbox #137, 04.12.2026): the founder's choice of the history for new members goes
    // to the main window, which keeps it and tells the group (NewMemberHistoryService).
    connect(dossier, &AirGroupDossier::newMemberHistoryChosen, this,
            &GroupChatForm::newMemberHistoryChosen);
    // KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 25): Hide the member list goes to
    // the main window, which keeps it and tells the group (GroupHiddenListService).
    connect(dossier, &AirGroupDossier::hiddenListChosen, this, &GroupChatForm::hiddenListChosen);
    // KHANDAQ (task 31, docs/AUTO-DELETE.md section 9, rule 2): Auto-delete my messages opens its
    // choices under the row.
    connect(dossier, &AirGroupDossier::autoDeleteMenuRequested, this, &GroupChatForm::chooseAutoDelete);
    // KHANDAQ (parity GRP-06): the main window lets go of the texts that wait for the group first.
    connect(dossier, &AirGroupDossier::clearHistoryRequested, this,
            [this] { emit clearHistoryRequested(group->getPersistentId()); });
    connect(dossier, &AirGroupDossier::removeSystemMessagesRequested, this, [this] {
        chatLog.removeSystemMessages();
        refreshMembers();
    });
    connect(dossier, &AirGroupDossier::passwordAsked, this,
            [this] { emit passwordAsked(group->getPersistentId()); });
    connect(dossier, &AirGroupDossier::selfNameRequested, this, &GroupChatForm::setNameInGroup);
    connect(privateThread, &AirPrivateThread::sendRequested, this, &GroupChatForm::sendPrivate);
    connect(composer, &AirComposer::readOnlyActionRequested, this, &GroupChatForm::askToWrite);
    connect(chatWidget, &ChatWidget::heldFileAccepted, this,
            [this](const ToxFile& file) { emit heldFileAccepted(group->getPersistentId(), file); });
    connect(chatWidget, &ChatWidget::groupFileSendCancelled, this, [this](const ToxFile& file) {
        emit groupFileSendCancelled(group->getPersistentId(), file);
    });
    connect(chatWidget, &ChatWidget::groupFileWanted, this, [this](const ToxFile& file, bool wanted) {
        emit groupFileWanted(group->getPersistentId(), file, wanted);
    });
    connect(chatWidget, &ChatWidget::groupFileSentAgain, this, [this](const ToxFile& file) {
        emit groupFileSentAgain(group->getPersistentId(), file);
    });
    connect(chatWidget, &ChatWidget::authorClicked, this, &GroupChatForm::showAuthorMenu);
    // KHANDAQ (30.11.2026, owner task 9): and so does a name in a system row, by the key it keeps.
    connect(chatWidget, &ChatWidget::memberNameClicked, this, &GroupChatForm::showMemberMenu);
    // KHANDAQ (26.11.2026): a mention opens the member's menu as their name does.
    connect(chatWidget, &ChatWidget::mentionClicked, this,
            [this](const QString& memberKey, QPoint globalPos) {
                showMemberMenu(memberKey, group->resolveToxPk(ToxPk(memberKey)), globalPos);
            });

    // KHANDAQ (26.11.2026): "@" at the start of a word offers the members over the field.
    mentionList = new AirMentionList(msgEdit, this);
    connect(mentionList, &AirMentionList::chosen, this, &GroupChatForm::insertMention);
    connect(mentionList, &AirMentionList::dismissed, this, [this] {
        int start = -1;
        QString query;
        mentionDismissedAt =
            Air::mentionQueryAt(msgEdit->toPlainText(), msgEdit->textCursor().position(), &start,
                                &query)
                ? start
                : -1;
    });
    connect(msgEdit, &ChatTextEdit::textChanged, this, &GroupChatForm::refreshMentions);
    connect(msgEdit, &QTextEdit::cursorPositionChanged, this, &GroupChatForm::refreshMentions);

    connect(msgEdit, &ChatTextEdit::tabPressed, tabber, &TabCompleter::complete);
    connect(msgEdit, &ChatTextEdit::keyPressed, tabber, &TabCompleter::reset);
    connect(msgEdit, &ChatTextEdit::textChanged, this, &GroupChatForm::refreshCounter);
    // KHANDAQ (0.2.60): a pasted picture is offered as in a chat with a person (it was not taken).
    takePastedImages();
    connect(quotePreview, &ChatQuotePreview::changed, this, &GroupChatForm::refreshCounter);
    connect(headWidget, &ChatFormHeader::callTriggered, this, &GroupChatForm::onCallClicked);
    connect(headWidget, &ChatFormHeader::micMuteToggle, this, &GroupChatForm::onMicMuteToggle);
    connect(headWidget, &ChatFormHeader::volMuteToggle, this, &GroupChatForm::onVolMuteToggle);
    connect(headWidget, &ChatFormHeader::nameChanged, chatGroup, &Group::setName);
    connect(group, &Group::titleChanged, this, &GroupChatForm::onTitleChanged);
    connect(group, &Group::userJoined, this, &GroupChatForm::onUserJoined);
    connect(group, &Group::userLeft, this, &GroupChatForm::onUserLeft);
    connect(group, &Group::peerNameChanged, this, &GroupChatForm::onPeerNameChanged);
    // KHANDAQ (names, 30.11.2026, NAMES.md §9, audit X-3): the quote of a reply names a member as
    // this device does, found by the end of the key its head carries, and no longer by the name
    // the head carries. KHANDAQ (01.12.2026, #102): and in the tone they have here.
    chatWidget->setReplyAuthors([this](const QString& keyEnd) -> Air::QuotedAuthor {
        for (const Air::GroupMember& member : members) {
            if (Air::isEndOfKey(keyEnd, member.publicKey)) {
                const Friend* const contact = friendList.findFriend(ToxPk(member.publicKey));
                const QString alias = contact && contact->hasAlias()
                                          ? contact->getNameWithoutSuffix()
                                          : QString();
                return Air::QuotedAuthor(
                    Air::QuotedAuthor::Kind::Person,
                    Air::quotedName(member.name, alias, member.publicKey,
                                    Names::fallbackLabel(member.publicKey, Names::Role::Member)),
                    Air::toneIndex(member.publicKey));
            }
        }
        return Air::QuotedAuthor();
    });
    // KHANDAQ (02.12.2026, inbox #113): the line over a forward an older version wrote with its
    // word for its author names them by the name they gave themselves (replyAuthorOf).
    chatWidget->setOwnNames([this](const ChatLogItem& item) { return replyAuthorOf(item).name; });

    // Who is in the group and what you may do come from toxcore; changes that come together are
    // shown once, and presence, which has no signal, is asked again while the conversation shows.
    refreshLater.setSingleShot(true);
    refreshLater.setInterval(0);
    connect(&refreshLater, &QTimer::timeout, this, &GroupChatForm::refreshMembersIfShown);
    privateClock.start();
    privateSettle.setSingleShot(true);
    connect(&privateSettle, &QTimer::timeout, this, [this] { followPrivateReturn(-1); });
    refreshTicker.setInterval(refreshTickMs);
    connect(&refreshTicker, &QTimer::timeout, this, &GroupChatForm::refreshMembersIfChanged);
    // KHANDAQ (28.11.2026, review): our edits that waited go a grace after someone came, as the
    // texts that wait do: toxcore drops a packet from a peer it has no peer info for yet.
    editsLater.setSingleShot(true);
    editsLater.setInterval(GroupMessageDispatcher::joinGraceMs);
    connect(&editsLater, &QTimer::timeout, this, &GroupChatForm::sendPendingEdits);
    const auto later = [this] { refreshLater.start(); };
    connect(group, &Group::numPeersChanged, this, later);
    // KHANDAQ (GRP-19): left with its history, or joined again.
    connect(group, &Group::leftChanged, this, later);
    // KHANDAQ (task 24, docs/LARGE-FILES.md section 11.2): a file of a member that stopped says why
    // by whether its sender is online now.
    chatWidget->setMemberOnline(
        [this](const ToxPk& member) { return group->getPeerList().contains(member); });
    connect(group, &Group::numPeersChanged, chatWidget, [this] { chatWidget->refreshSenders(); });
    connect(group, &Chat::displayedNameChanged, this, later);
    // KHANDAQ (inbox #138): the members show the end of a key that came or went with no line.
    connect(group, &Group::shownNamesChanged, this, later);
    connect(&core, &Core::groupModerationChanged, this, [this, later](int groupnumber) {
        if (static_cast<uint32_t>(groupnumber) == group->getId()) {
            later();
        }
    });
    // KHANDAQ (inbox #50, parity with iOS 29.11): a member who left, said so or was removed, is
    // not shown offline among the members known here.
    connect(&core, &Core::groupMemberLeft, this,
            [this, later](int groupnumber, const ToxPk& memberKey) {
                if (static_cast<uint32_t>(groupnumber) == group->getId() && airLocal) {
                    // KHANDAQ (13.12.2026, MEMBERS.md g1): the peers read again first, which toxcore
                    // lists without them now. The group read them a moment later
                    // (regeneratePeerListSoon), and a conversation out of sight kept the members it
                    // still had from it (keepListedMembers): the member came back, offline, and the
                    // invite list said they were in the group (DESIGN-group-invite-members.md 3).
                    group->regeneratePeerList();
                    airLocal->forgetMember(groupKey(), memberKey.toString());
                    later();
                }
            });
    settings.connectTo_hiddenMembersChanged(this, [this, later](QStringList const&) {
        later();
        // KHANDAQ (GRP-09): the private messages with a member hidden or shown again.
        if (privateThread->isOpen()) {
            privateThread->setLines(privateLinesShown(privateThread->peerKey()));
        }
    });

    // KHANDAQ (0.2.57): Report, after the actions of every conversation; prepareChatMenu shows it
    // on a message of someone else only.
    menu.addSeparator();
    reportAction = menu.addAction(QString(), this, [this] { report(); });

    if (settings.getShowGroupJoinLeaveMessages()) {
        addSystemInfoMessage(QDateTime::currentDateTime(), SystemMessageType::selfJoinedGroup, {});
    }

    setAcceptDrops(true);
    retranslateUi();
    Translator::registerHandler(std::bind(&GroupChatForm::retranslateUi, this), this);
}

GroupChatForm::~GroupChatForm()
{
    if (settings.getShowGroupJoinLeaveMessages()) {
        addSystemInfoMessage(QDateTime::currentDateTime(), SystemMessageType::selfLeftGroup, {});
    }
    Translator::unregister(this);
}

void GroupChatForm::setAutoDelete(Air::AutoDelete::People* people)
{
    autoDelete = people;
    if (people) {
        // Our own timer changed (here, by the default, Apply to chats): the row says it at once.
        connect(people, &Air::AutoDelete::People::heldChanged, this, [this](const QString& chat) {
            if (chat == Air::AutoDelete::People::groupChat(group->getPersistentId().toString()) && dossier->isOpen()) {
                dossier->setInfo(dossierInfo());
            }
        });
    }
}

void GroupChatForm::chooseAutoDelete(const QPoint& globalPos)
{
    if (!autoDelete) {
        return;
    }
    const QString groupId = group->getPersistentId().toString();
    const qint64 chosen = AirAutoDeleteMenu::choose(
        dossier, globalPos, autoDelete->ownPeriod(groupId),
        {AirStrings::text(AirStrings::Text::AutoDeleteNoteOwn), AirStrings::text(AirStrings::Text::AutoDeleteNoteOld)},
        true);
    if (chosen >= 0 && autoDelete) {
        autoDelete->setOwn(groupId, chosen, false);
    }
}

qint64 GroupChatForm::menuExpires(ChatLogIdx idx) const
{
    if (!autoDelete || idx < chatLog.getFirstIdx() || idx >= chatLog.getNextIdx()) {
        return 0;
    }
    const ChatLogItem& item = chatLog.at(idx);
    const QString groupId = group->getPersistentId().toString();
    switch (item.getContentType()) {
    case ChatLogItem::ContentType::message:
        return autoDelete->expiresOf(Air::textEntryKey(groupId, item.getSender().toString(),
                                                       item.getTimestamp().toMSecsSinceEpoch()));
    case ChatLogItem::ContentType::fileTransfer:
        return autoDelete->expiresOf(Air::fileEntryKey(groupId, item.getContentAsFile().file.resumeFileId));
    case ChatLogItem::ContentType::systemMessage:
        break;
    }
    return 0;
}

void GroupChatForm::showCommunityHint()
{
    const bool explains = Air::Community::explainsItself(group->getPersistentId().getByteArray());
    const Air::Community::Hint hint =
        Air::Community::hintOf(explains, !group->isLeft(), !airLocal || airLocal->communityHintSeen());
    communityCard->setVisible(hint.card);
}

void GroupChatForm::setAir(AirLocal* local, AirSource* source)
{
    airLocal = local;
    airSource = source;
    showCommunityHint();
    // KHANDAQ (inbox #137, 04.12.2026): the pictures of the group kept as previews say so.
    const QByteArray chatId = group->getPersistentId().getByteArray();
    chatWidget->setPreviewFiles([local, chatId](const QByteArray& fileId) {
        return local && local->isNewMemberHistoryPreview(chatId, fileId);
    });
    // KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 5): and so do they in the gallery of the group.
    dossier->attachments()->setPreviewFiles([local, chatId](const QByteArray& fileId) {
        return local && local->isNewMemberHistoryPreview(chatId, fileId);
    });
    if (airLocal) {
        // KHANDAQ (sounds v2, 30.11.2026): Mute notifications from the header (rule 15), under the
        // key the dossier's switch keeps the group's mute.
        const ToxPk groupKey(group->getPersistentId().getByteArray());
        AirMuteMenu::attach(*headWidget, AirMuteMenu::Chat{airLocal, groupKey});
    }
    if (airSource) {
        connect(airSource, &AirSource::networkChanged, &refreshLater, QOverload<>::of(&QTimer::start));
        // KHANDAQ (inbox #81): a contact behind a member has a new photo, or none now.
        connect(airSource, &AirSource::avatarChanged, this, [this](const QString& photoKey) {
            if (memberContactCache.keeps(photoKey)) {
                refreshLater.start();
            }
        });
        // KHANDAQ (beta ideas 2026-11-20): what the field holds, typed and not sent, shows in the
        // row as a draft; sending empties the field and with it the draft.
        connect(msgEdit, &ChatTextEdit::textChanged, this, [this] {
            // KHANDAQ (28.11.2026): the words of an edit are no draft; the draft comes back with
            // the field once the edit ends (GenericChatForm::endEdit).
            if (airSource && !isEditing()) {
                airSource->setDraft(AirSource::groupEntryId(group->getPersistentId()),
                                    draftText());
            }
        });
    }
    if (airLocal) {
        connect(airLocal, &AirLocal::privateLinesChanged, this,
                [this](const QString& changedGroup, const QString& peerKey) {
                    if (changedGroup == groupKey() && privateThread->isOpen()
                        && privateThread->peerKey() == peerKey) {
                        privateThread->setLines(privateLinesShown(peerKey));
                    }
                });
        // KHANDAQ (26.11.2026): a member who became a contact is offered as one from now on.
        connect(airLocal, &AirLocal::memberContactsChanged, &refreshLater,
                QOverload<>::of(&QTimer::start));
        // KHANDAQ (inbox #81): and their tiles show the contact's photo. A contact behind a
        // member who changed, removed among others, is looked up again.
        connect(airLocal, &AirLocal::memberContactsChanged, this,
                [this] { memberContactCache.clear(); });
        connect(airLocal, &AirLocal::changed, this, [this](const ToxPk& contactPk) {
            // KHANDAQ (10.12.2026): an open dossier says the mute chosen from its menu.
            if (contactPk == ToxPk(group->getPersistentId().getByteArray()) && dossier->isOpen()) {
                dossier->setInfo(dossierInfo());
            }
            if (memberContactCache.keeps(contactPk.toString())) {
                memberContactCache.clear();
                refreshLater.start();
            }
        });
        // KHANDAQ (28.11.2026, review): the edits that waited for the group when the app last ran
        // wait on (refreshMembers sends them).
        for (const Air::LocalStore::PendingEdit& edit : airLocal->pendingGroupEdits(groupKey())) {
            pendingEdits.insert(edit.wireId, edit.packet);
        }
        // KHANDAQ (wave 1, 30.11.2026): the pinned message of the group, on this device.
        setPinStore(local, AirSource::groupEntryId(group->getPersistentId()));
    }
    refreshMembers();
}

void GroupChatForm::openPrivate(const QString& peerKey)
{
    QString name;
    for (const Air::GroupMember& member : members) {
        if (member.publicKey == peerKey) {
            name = member.name;
            break;
        }
    }
    if (name.isEmpty()) {
        // The member left meanwhile: the messages kept stay readable under the name the group had.
        name = group->resolveToxPk(ToxPk(peerKey));
    }
    showPrivate(name, peerKey);
}

bool GroupChatForm::isPrivateOpen(const QString& peerKey) const
{
    return privateThread->isOpen() && privateThread->peerKey() == peerKey;
}

bool GroupChatForm::offersRename() const
{
    const int groupNumber = static_cast<int>(group->getId());
    return Air::canRenameGroup(airRole(core.getGroupSelfRole(groupNumber)),
                               core.getGroupTopicLock(groupNumber) == TOX_GROUP_TOPIC_LOCK_ENABLED);
}

#ifdef KHANDAQ_SCREENSHOT_HOOK
void GroupChatForm::memberMenuForShots(const QString& memberKey)
{
    const QPoint at = mapToGlobal(rect().center());
    QTimer::singleShot(0, this, [this, memberKey, at] {
        const QString name = group->resolveToxPk(ToxPk(memberKey));
        showMemberMenu(memberKey,
                       Air::authorUnnamed(name, memberKey) ? Air::unnamedAuthorName(memberKey)
                                                           : name,
                       at);
    });
}

void GroupChatForm::memberItemForShots(const QString& memberKey, const QString& item)
{
    static const QHash<QString, Air::MemberItem> items{
        {QStringLiteral("write"), Air::MemberItem::Write},
        {QStringLiteral("open"), Air::MemberItem::Open},
        {QStringLiteral("add"), Air::MemberItem::Add},
        {QStringLiteral("mute"), Air::MemberItem::Mute},
        {QStringLiteral("unmute"), Air::MemberItem::Unmute},
        {QStringLiteral("hide"), Air::MemberItem::Hide},
        {QStringLiteral("show"), Air::MemberItem::Show},
        {QStringLiteral("details"), Air::MemberItem::Details},
        {QStringLiteral("botInfo"), Air::MemberItem::BotInfo},
        {QStringLiteral("makeModerator"), Air::MemberItem::MakeModerator},
        {QStringLiteral("makeMember"), Air::MemberItem::MakeMember},
        {QStringLiteral("makeObserver"), Air::MemberItem::MakeObserver},
        {QStringLiteral("remove"), Air::MemberItem::Remove},
    };
    if (!items.contains(item)) {
        qWarning() << "No member item:" << item;
        return;
    }
    // A member named as their row names them stands for their key (a walk does not know the key a
    // group gave someone).
    QString key = memberKey;
    for (const Air::GroupMember& listed : members) {
        if (!listed.isSelf && listed.name == memberKey) {
            key = listed.publicKey;
        }
    }
    Air::GroupMember member;
    memberWithKey(key, group->resolveToxPk(ToxPk(key)), &member);
    dossier->runMemberItem(member, items.value(item), memberInfo(member));
}

void GroupChatForm::hideMemberForShots(const QString& memberKey, bool hidden)
{
    Air::GroupMember member;
    member.publicKey = memberKey;
    // As the transcript names them: a member toxcore does not list is "Member #" and their key.
    const QString name = group->resolveToxPk(ToxPk(memberKey));
    member.name = Air::authorUnnamed(name, memberKey) ? Air::unnamedAuthorName(memberKey) : name;
    setMemberHidden(member, hidden);
}

void GroupChatForm::askMemberActionForShots(const QString& name, Air::MemberAction action)
{
    for (const Air::GroupMember& member : members) {
        if (member.name == name && !member.isSelf) {
            dossier->askForShots(member, action);
            return;
        }
    }
    qWarning() << "No member to ask about:" << name;
}
#endif

QString GroupChatForm::groupKey() const
{
    return group->getPersistentId().toString();
}

int GroupChatForm::peerIdOf(const QString& peerKey) const
{
    if (peerKey.isEmpty()) {
        return -1;
    }
    const int groupNumber = static_cast<int>(group->getId());
    for (const uint32_t peerId : core.getGroupPeerList(groupNumber)) {
        if (core.getGroupPeerPk(groupNumber, static_cast<int>(peerId)).toString() == peerKey) {
            return static_cast<int>(peerId);
        }
    }
    return -1;
}

void GroupChatForm::refreshMembersIfChanged()
{
    // KHANDAQ (task 19A, 03.12.2026): presence has no signal and is asked every tick while the
    // conversation shows; one question under one lock tells whether anything the members show
    // changed, before the four questions for each member that refreshMembers asks.
    // KHANDAQ (GRP-19): nothing of a group we left changes.
    if (group->isLeft()) {
        return;
    }
    ++quietTicks;
    if (quietTicks < fullRefreshTicks
        && core.getGroupPresenceStamp(static_cast<int>(group->getId())) == shownStamp) {
        return;
    }
    refreshMembers();
}

void GroupChatForm::refreshMembersIfShown()
{
    if (isVisible()) {
        refreshMembers();
        return;
    }
    keepListedMembers();
}

void GroupChatForm::keepListedMembers()
{
    // KHANDAQ (GRP-19): a group we left keeps the members it saw last as they are.
    if (!airLocal || group->isLeft()) {
        return;
    }
    const int groupNumber = static_cast<int>(group->getId());
    QStringList ownKeys{core.getGroupSelfPublicKey(groupNumber).toString()};
    for (const ToxPk& previous : core.getGroupPreviousSelfKeys(groupNumber)) {
        ownKeys.append(previous.toString());
    }
    QHash<QString, Air::GroupRole> roles;
    for (const Air::KnownMember& known : airLocal->knownMembers(groupKey())) {
        roles.insert(known.key.toUpper(), known.role);
    }
    QVector<Air::KnownMember> listed;
    const QMap<ToxPk, QString>& peers = group->getPeerList();
    listed.reserve(peers.size());
    for (auto it = peers.cbegin(); it != peers.cend(); ++it) {
        Air::KnownMember one;
        one.key = it.key().toString().toUpper();
        one.name = it.value();
        one.role = roles.value(one.key, Air::GroupRole::Member);
        listed.append(one);
    }
    airLocal->rememberMembers(groupKey(), listed, ownKeys);
}

void GroupChatForm::refreshLeft()
{
    const QByteArray chatId = group->getPersistentId().getByteArray();
    // Our own entries, by every key we had in the group: the last one as ours, a mention of it as of us.
    const QVector<ToxPk> ownKeys = core.getOwnGroupKeys(chatId);
    chatWidget->setGroupSelfKey(ownKeys.isEmpty() ? ToxPk() : ownKeys.last());
    chatWidget->setGroupPreviousKeys(ownKeys.isEmpty() ? ownKeys : ownKeys.mid(0, ownKeys.size() - 1));
    selfRole = Air::GroupRole::Member;
    voice = Air::GroupVoice::All;
    // Nothing goes to a group we left: no text, no edit, no mention.
    right = Air::ComposeRight::Observer;
    QVector<Air::GroupMember> roster;
    testClients.clear();
    if (airLocal) {
        QStringList own;
        for (const ToxPk& key : ownKeys) {
            own.append(key.toString());
        }
        const QVector<Air::KnownMember> known = airLocal->knownMembers(groupKey());
        roster = Air::withKnownMembers(roster, known, own, QDateTime::currentMSecsSinceEpoch());
        // KHANDAQ (GRP-11): the test clients it saw stay out of its list, as in a group we are in.
        QSet<QString> linked;
        for (Air::GroupMember& member : roster) {
            member.online = false;
            if (const Friend* const contact = friendList.findFriend(ToxPk(member.publicKey))) {
                member.name = contact->getNameWithoutSuffix();
            }
            if (!contactOf(member.publicKey).isNull()) {
                linked.insert(member.publicKey.toUpper());
            }
        }
        testClients = Air::testClientKeys(QString(), {}, known, linked);
    }
    members = Air::sortedRoster(Air::withSharedNamesMarked(roster));
    int counted = 0;
    for (const Air::GroupMember& member : shownMembers()) {
        counted += !member.old;
    }
    reach = Air::GroupReach::make(0, counted, 0, false, Air::GroupPrivacy::InviteOnly,
                                  counted < shownMembers().size());
    chatWidget->setMentionMembers(members);
    chatWidget->setMemberPhotos(memberPhotos(members));
    const QString leftWords = AirStrings::text(AirText::GroupLeftBar);
    headWidget->setSubtitle(leftWords);
    headWidget->updateCallButtons(false, false);
    // Its mute went with it (rule 7): no bell.
    headWidget->setNotificationsVisible(false);
    composer->setReadOnly(leftWords, QString());
    if (privateThread->isOpen()) {
        privateThread->close();
    }
    mentionList->setChoices({});
    refreshCounter();
    if (dossier->isOpen()) {
        dossier->setInfo(dossierInfo());
    }
}

void GroupChatForm::refreshMembers()
{
    // KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rule 2).
    if (group->isLeft()) {
        refreshLeft();
        return;
    }
    const int groupNumber = static_cast<int>(group->getId());
    shownStamp = core.getGroupPresenceStamp(groupNumber);
    quietTicks = 0;
    const int connection = core.getGroupConnection(groupNumber);
    const uint32_t selfPeer = core.getGroupSelfPeerId(groupNumber);
    // Our entries carry the key of the profile or the one the group knows us by; the name over
    // them opens no menu.
    chatWidget->setGroupSelfKey(core.getGroupSelfPublicKey(groupNumber));
    // KHANDAQ (inbox #74): nor does a key we had in the group before, which is no member either:
    // not listed, not kept, offered for no mention.
    const QVector<ToxPk> previousKeys = core.getGroupPreviousSelfKeys(groupNumber);
    chatWidget->setGroupPreviousKeys(previousKeys);
    selfRole = airRole(core.getGroupSelfRole(groupNumber));
    voice = airVoice(core.getGroupVoiceState(groupNumber));

    QVector<Air::GroupMember> roster;
    // KHANDAQ (inbox #50): the members listed now, as Air::LocalStore keeps them.
    QVector<Air::KnownMember> listedNow;
    QSet<QString> seenKeys;
    bool sawSelf = false;
    // KHANDAQ (inbox #105): the keys we had that toxcore lists and counts.
    int previousListed = 0;
    for (const uint32_t peerId : core.getGroupPeerList(groupNumber)) {
        const ToxPk peerPk = core.getGroupPeerPk(groupNumber, static_cast<int>(peerId));
        if (previousKeys.contains(peerPk)) {
            ++previousListed;
            continue;
        }
        if (peerPk.isEmpty() || seenKeys.contains(peerPk.toString())) {
            // Gone between the list and the question, or listed twice.
            continue;
        }
        seenKeys.insert(peerPk.toString());
        Air::GroupMember member;
        member.peerId = peerId;
        member.isSelf = selfPeer != std::numeric_limits<uint32_t>::max() && peerId == selfPeer;
        sawSelf = sawSelf || member.isSelf;
        member.publicKey = peerPk.toString();
        const QString name = core.getGroupPeerName(groupNumber, static_cast<int>(peerId));
        // KHANDAQ (names, 30.11.2026): shown cleaned, ours too (NAMES.md §5, §7).
        const QString ownName = name.isEmpty() && member.isSelf ? core.getUsername() : name;
        member.name = member.isSelf
                          ? Names::displayName(ownName, member.publicKey, Names::Role::Member)
                          : friendList.decideNickname(peerPk, name);
        member.handleName = Names::sanitizeIncomingName(ownName);
        member.role = member.isSelf
                          ? selfRole
                          : airRole(core.getGroupPeerRole(groupNumber, static_cast<int>(peerId)));
        member.online = member.isSelf || core.isGroupPeerOnline(groupNumber, static_cast<int>(peerId));
        roster.append(member);
        if (!member.isSelf) {
            // The name the member gives themselves, not the one this device gives a contact.
            Air::KnownMember known;
            known.key = member.publicKey;
            known.name = name;
            known.role = member.role;
            listedNow.append(known);
        }
    }
    if (!sawSelf) {
        // toxcore has not listed you yet: you are in the group all the same.
        Air::GroupMember self;
        self.peerId = selfPeer;
        self.isSelf = true;
        self.name = Names::displayName(core.getUsername(),
                                       core.getGroupSelfPublicKey(groupNumber).toString(),
                                       Names::Role::Member);
        self.handleName = Names::sanitizeIncomingName(core.getUsername());
        self.role = selfRole;
        self.online = true;
        roster.append(self);
    }
    // KHANDAQ (inbox #50, parity with iOS 29.11): after a start toxcore lists only the members who
    // reconnected, and a group of 19 read 7 and grew back slowly. The members it lists are kept on
    // this device, and the others it knew are shown from there: offline, under the name they had
    // last, not counted online, and with no private message or role to change until they
    // reconnect (Air::GroupMember::listed).
    // KHANDAQ (GRP-11): the members kept here, whose names say a test client when toxcore lists them not.
    QVector<Air::KnownMember> keptNow;
    if (airLocal) {
        QStringList ownKeys{core.getGroupSelfPublicKey(groupNumber).toString()};
        for (const ToxPk& previous : previousKeys) {
            ownKeys.append(previous.toString());
        }
        airLocal->rememberMembers(groupKey(), listedNow, ownKeys);
        const QVector<Air::KnownMember> known = airLocal->knownMembers(groupKey());
        keptNow = known;
        // KHANDAQ (names, 30.11.2026): kept as they came, shown cleaned (withKnownMembers), a
        // contact as the contacts show them.
        roster = Air::withKnownMembers(roster, known, ownKeys, QDateTime::currentMSecsSinceEpoch());
        for (Air::GroupMember& member : roster) {
            const Friend* const contact =
                member.listed ? nullptr : friendList.findFriend(ToxPk(member.publicKey));
            if (contact) {
                member.name = contact->getNameWithoutSuffix();
            }
        }
    }
    // Synced, or still connecting with members reached: a founder's group back from the save
    // stays connecting while the members come to it, and messages go to those online all the
    // same. Nobody is online while the group reaches nobody.
    bool reachesSomeone = false;
    for (const Air::GroupMember& member : roster) {
        reachesSomeone = reachesSomeone || (member.online && !member.isSelf);
    }
    const bool connected = connection == 1 || (connection == 0 && reachesSomeone);
    for (Air::GroupMember& member : roster) {
        member.online = connected && member.online;
    }
    // KHANDAQ (UX-1, 03.12.2026): nor while our own node is not online, which toxcore keeps
    // counting the members online a while after the network goes: no dot, no count, nobody gets
    // it now, and the edits that wait keep waiting.
    selfNetwork = airSource ? airSource->networkState() : Air::NetworkState::Direct;
    roster = Air::membersWhileOwnNode(roster, Air::nodeOnline(selfNetwork));
    // Our files that wait say whether they wait for our node or for the members.
    chatWidget->setNetwork(selfNetwork);
    // KHANDAQ (GRP-11, docs/MEMBERS.md v2, "Automated test clients"): a member who is not us, not
    // linked to a contact by the group exchange, and has the name of an automated test client is left
    // out of the list and of every number, toxcore's count of the peers too.
    QSet<QString> linked;
    for (const QVector<Air::KnownMember>* part : {&listedNow, &keptNow}) {
        for (const Air::KnownMember& one : *part) {
            if (!contactOf(one.key).isNull()) {
                linked.insert(one.key.toUpper());
            }
        }
    }
    testClients = Air::testClientKeys(core.getGroupSelfPublicKey(groupNumber).toString(), listedNow,
                                      keptNow, linked);
    int testClientsListed = 0;
    for (const Air::KnownMember& one : listedNow) {
        testClientsListed += testClients.contains(one.key.toUpper()) ? 1 : 0;
    }
    // KHANDAQ (names, 30.11.2026): two members of one name are both listed, told apart by key.
    members = Air::sortedRoster(Air::withSharedNamesMarked(roster));
    const QVector<Air::GroupMember> shown = shownMembers();
    // KHANDAQ (names, 30.11.2026, NAMES.md §4, §9): the mentions and the quotes of the transcript
    // name them so. KHANDAQ (01.12.2026, #102): and the tiles beside their messages wear their
    // photos.
    chatWidget->setMentionMembers(members);
    chatWidget->setMemberPhotos(memberPhotos(members));

    int online = 0;
    int counted = 0;
    for (const Air::GroupMember& member : shown) {
        online += member.online && !member.isSelf;
        counted += !member.old;
    }
    // KHANDAQ (28.11.2026, review): someone is reachable: our edits that waited go.
    if (!pendingEdits.isEmpty() && online > 0 && !editsLater.isActive()) {
        editsLater.start();
    }
    // KHANDAQ (inbox #105, docs/MEMBERS.md): the keys that are gone are not in that count already
    // (Core::getGroupNumberPeers), those we had are.
    const uint32_t peerCount = core.getGroupNumberPeers(groupNumber);
    reach = Air::GroupReach::make(peerCount == std::numeric_limits<uint32_t>::max()
                                      ? 0
                                      : static_cast<int>(peerCount) - previousListed
                                            - testClientsListed,
                                  counted, online, connected,
                                  airPrivacy(core.getGroupPrivacyState(groupNumber)),
                                  counted < shown.size());
    right = Air::composeRight(selfRole, voice);
    // KHANDAQ (UX-1, 03.12.2026, #110): our private messages that waited for our own node.
    followPrivateReturn(peerCount == std::numeric_limits<uint32_t>::max()
                            ? 0
                            : static_cast<int>(peerCount));
    // KHANDAQ (UX-1, 02.12.2026): while our own node is not online, nothing of the members'
    // presence is known: the line under the name says the state of our node in the words of the
    // Network screen, with no count, and nobody gets it now (head-and-field, "Our own node is off
    // or connecting"). toxcore counts a group connected for a while after the network goes.
    const bool nodeOnline = Air::nodeOnline(selfNetwork);

    headWidget->setSubtitle(nodeOnline ? AirStrings::groupHeaderText(reach)
                                       : AirStrings::networkTitle(selfNetwork));
    // KHANDAQ (GRP-19): the bell of Mute notifications (AirMuteMenu::attach), back after a join again.
    headWidget->setNotificationsVisible(!airLocal.isNull());
    headWidget->updateCallButtons(true, inCall);

    // While you may write: why a message cannot go now, under the field; nothing while someone
    // gets it (task 19A: who gets it is the dossier's).
    if (right == Air::ComposeRight::Write) {
        composer->setReadOnly(QString(), QString());
        refreshComposeHint();
    } else {
        const bool founderOnly = right == Air::ComposeRight::FounderOnly;
        const bool nobody = Air::askable(members, founderOnly).isEmpty();
        // The button stays and says why it waits: an observer, whose private messages toxcore
        // refuses too, or nobody known to ask.
        composer->setReadOnly(AirStrings::groupReadOnlyText(right), AirStrings::groupAskText(right),
                              AirStrings::groupAskUnavailableText(right, nobody));
    }
    refreshPrivateRight();
    refreshCounter();
    if (privateThread->isOpen()) {
        privateThread->setContact(!contactOf(privateThread->peerKey()).isNull());
        privateThread->setContactOffered(!hidesMember(privateThread->peerKey()));
    }
    if (mentionList->isVisible()) {
        refreshMentions();
    }

    if (dossier->isOpen()) {
        dossier->setInfo(dossierInfo());
    }
    // KHANDAQ (GRP-02, rule 5): the member's own page follows them.
    refreshMemberPage();
}

void GroupChatForm::refreshComposeHint()
{
    if (right != Air::ComposeRight::Write) {
        return;
    }
    const Air::GroupHint hint = groupHint();
    // KHANDAQ (GRP-10, docs/GROUP-SETTINGS.md section 4, rule 9.4): while the join after Enter
    // password waits for an invitation, who to ask for one, in place of the words of offline.
    const QString waits = hint.kind == Air::GroupHint::Kind::Offline ? joinWaitsText() : QString();
    // KHANDAQ (MED-19, 14.12.2026): what shows goes into the queue now, a recording with its Send
    // or the question of files: the line says it waits, not that Send does.
    const bool forQueue =
        (showsRecordingToSend() && canSendRecordingNow()) || showsFilesToSend();
    composer->setHint(waits.isEmpty() ? AirStrings::groupHintText(hint, forQueue) : waits,
                      hint.dot);
}

void GroupChatForm::refreshCounter()
{
    // The room left once a tenth of a group message remains; past the limit the text goes in
    // parts, as to one person: GroupMessageDispatcher cuts it at toxcore's group limit.
    // KHANDAQ (parity 28.11.2026): counted, not encoded, at each key.
    const int bytes = Air::utf8Length(outgoingText());
    // KHANDAQ (28.11.2026): an edit goes whole in one packet (Air::editTextLimitBytes).
    const Air::ComposeRoom room = Air::composeRoom(
        bytes, isEditing() ? Air::editTextLimitBytes : Air::groupMessageLimitBytes);
    composer->setCounter(room.shown && right == Air::ComposeRight::Write
                             ? AirStrings::composeCounterText(room.left)
                             : QString());
    // Send waits while nobody would get the message: see Air::GroupHint::sendWaits. KHANDAQ
    // (parity MSG-03): Save of a text that never left changes it where it waits, and sends nothing.
    const bool inPlace = isEditing() && editWayOf(editedEntry()) == Air::EditWay::InPlace;
    // KHANDAQ (MED-19, 13.12.2026): a circle in its preview goes into the group's queue; since
    // 14.12.2026 a voice note being recorded too.
    const bool recordingGoes = showsRecordingToSend() && canSendRecordingNow();
    composer->setSendBlocked(groupHint().sendWaits() && !inPlace && !recordingGoes);
}

Air::GroupHint GroupChatForm::groupHint() const
{
    return Air::GroupHint::make(reach, selfNetwork);
}

bool GroupChatForm::canSendNow() const
{
    return right == Air::ComposeRight::Write
           && !groupHint().sendWaits();
}

bool GroupChatForm::canSendRecordingNow() const
{
    return right == Air::ComposeRight::Write;
}

void GroupChatForm::toSendShownChanged()
{
    refreshComposeHint();
    refreshCounter();
}

void GroupChatForm::showEvent(QShowEvent* event)
{
    GenericChatForm::showEvent(event);
    refreshMembers();
    refreshTicker.start();
}

void GroupChatForm::hideEvent(QHideEvent* event)
{
    refreshTicker.stop();
    setPushToTalk(pushToTalk.stop());
    GenericChatForm::hideEvent(event);
}

void GroupChatForm::offerSelfNameFix()
{
    privateThread->close();
    dossier->setInfo(dossierInfo());
    if (!dossier->isOpen()) {
        dossier->open();
    }
    dossier->offerSelfNameFix();
}

void GroupChatForm::showDossier()
{
    if (!dossier->isOpen()) {
        toggleDossier();
    }
}

void GroupChatForm::toggleDossier()
{
    if (dossier->isOpen()) {
        dossier->close();
        return;
    }
    privateThread->close();
    dossier->setInfo(dossierInfo());
    dossier->open();
}

AirGroupInfo GroupChatForm::dossierInfo() const
{
    AirGroupInfo info;
    info.name = group->getDisplayedName();
    info.groupKey = groupKey();
    info.wallpaper = AirWallpaperPage::chatValueOf(settings.getDrawnChatWallpaperOf(wallpaperKey()));
    info.tone = Air::toneIndex(groupKey());
    info.reach = reach;
    info.selfRole = selfRole;
    info.voice = voice;
    info.network = selfNetwork;
    // KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rule 2): of a group we left, its name, its key
    // as it shared it, and the members this device saw last; nothing toxcore holds any more.
    if (group->isLeft()) {
        info.left = true;
        bool sharesKey = false;
        if (airLocal) {
            const QString key = Air::LocalStore::normalizedKey(groupKey());
            for (const Air::LocalStore::LeftGroup& left : airLocal->leftGroups()) {
                if (left.groupKey == key) {
                    sharesKey = left.sharesKey;
                }
            }
        }
        info.privacy = sharesKey ? Air::GroupPrivacy::Open : Air::GroupPrivacy::InviteOnly;
        // KHANDAQ (GRP-30, docs/LINKS.md section 5): its link by the name this device kept, all
        // there is of a group we left, as on the phones.
        info.linkName = Air::groupLinkName(group->getPersistentId().getByteArray(), QString(),
                                           QString(), group->getName());
        info.systemMessages = chatLog.systemMessageCount();
        info.members = shownMembers();
        // KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 17): as to an ordinary
        // member, by the state it kept.
        info.listHidden = listHiddenFromUs();
        info.memberPhotos = memberPhotos(info.members);
        return info;
    }
    const int groupNumber = static_cast<int>(group->getId());
    // KHANDAQ (beta feedback 2026-11-22): the name toxcore gives the members, as our row says it.
    info.selfName = core.getGroupSelfName(groupNumber);
    if (info.selfName.isEmpty()) {
        info.selfName = core.getUsername();
    }
    // KHANDAQ (GRP-10, docs/GROUP-SETTINGS.md section 6, rule 6): toxcore holds a default before
    // the group synced here, public, which is no privacy of the group: none is known then, and the
    // key is shared by nothing (rule 38: a privacy that cannot be read is not public).
    const bool synced = core.groupSyncedHere(group->getPersistentId().getByteArray());
    info.privacyKnown = synced;
    info.privacy = synced ? airPrivacy(core.getGroupPrivacyState(groupNumber))
                          : Air::GroupPrivacy::InviteOnly;
    // KHANDAQ (GRP-30, docs/LINKS.md section 5): the name of its link as the phones name the group:
    // the topic toxcore holds, else its name, else the name this device kept, each as it is shown.
    info.linkName =
        Air::groupLinkName(group->getPersistentId().getByteArray(), core.getGroupTopic(groupNumber),
                           core.getGroupName(groupNumber), group->getName());
    // KHANDAQ (inbox #13, 27.11): with selfRole, whether the dossier offers Rename.
    info.topicLocked = core.getGroupTopicLock(groupNumber) == TOX_GROUP_TOPIC_LOCK_ENABLED;
    // KHANDAQ (parity GRP-05): toxcore takes a change while the group is connected or connects.
    info.setup.connected = core.getGroupConnection(groupNumber) >= 0;
    // KHANDAQ (GRP-10, docs/GROUP-SETTINGS.md section 6, rules 1 and 5): Set or None to everyone,
    // the password itself to the founder alone; read from toxcore each time, kept nowhere else.
    const QString password = core.getGroupPassword(groupNumber);
    info.setup.hasPassword = !password.isEmpty();
    if (selfRole == Air::GroupRole::Founder) {
        info.setup.password = password;
    }
    // KHANDAQ (GRP-10, section 3, rule 2, and section 6): before the group synced toxcore holds
    // its own default, not the group's limit: no number then.
    info.setup.peerLimit = synced ? core.getGroupPeerLimit(groupNumber) : 0;
    info.setup.peers = static_cast<int>(core.getGroupNumberPeers(groupNumber));
    info.systemMessages = chatLog.systemMessageCount();
    info.setup.asksPassword = core.groupTakesPassword(group->getPersistentId().getByteArray());
    info.setup.joinWaits = joinWaitsText();
    // KHANDAQ (inbox #137, 04.12.2026): the history for new members as this device holds it.
    info.setup.newMemberHistory =
        airLocal ? airLocal->newMemberHistorySetting(group->getPersistentId().getByteArray())
                 : Air::NewMemberHistory::settingUnknown;
    // KHANDAQ (task 31, docs/AUTO-DELETE.md section 2): our own timer, to every member who may write.
    info.setup.offersAutoDelete =
        autoDelete
        && Air::AutoDelete::offersTimer(false, false, Air::Community::isCommunity(group->getPersistentId().getByteArray()),
                                        false, false, !group->isLeft(), selfRole == Air::GroupRole::Observer);
    info.setup.autoDeleteOwn = autoDelete ? autoDelete->ownPeriod(group->getPersistentId().toString()) : 0;
    // KHANDAQ (GRP-11): the list of the dossier and its search leave the test clients out.
    info.members = shownMembers();
    // KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rules 17 and 25): what the list shows of
    // them, and the switch of the founder and the moderators as the state held says.
    info.listHidden = listHiddenFromUs();
    if (airLocal) {
        const Air::GroupHiddenList::State held =
            airLocal->groupHiddenListHeld(group->getPersistentId().getByteArray());
        info.setup.listHidden = !held.isEmpty() && held.hidden;
    }
    const QStringList hiddenMembers = settings.getHiddenMembers();
    for (const Air::GroupMember& member : members) {
        if (member.publicKey.isEmpty()) {
            continue;
        }
        if (airLocal && airLocal->isMuted(ToxPk(member.publicKey))) {
            info.mutedMembers.insert(member.publicKey);
        }
        if (hiddenMembers.contains(member.publicKey)) {
            info.hiddenMembers.insert(member.publicKey);
        }
    }
    // KHANDAQ (10.12.2026, docs/SOUNDS.md rule 11): until when it is muted, and its sound.
    if (airLocal) {
        const ToxPk groupPk(group->getPersistentId().getByteArray());
        info.mutedUntil = airLocal->mutedUntil(groupPk);
        info.chatSound = airLocal->chatSound(groupPk);
    }
    info.candidates = inviteCandidates();
    for (const Air::GroupMember& member : members) {
        const Air::LocalStore::MemberContact contact =
            member.isSelf ? Air::LocalStore::MemberContact() : contactOf(member.publicKey);
        if (!contact.isNull()) {
            info.memberContacts.insert(member.publicKey, contact);
        }
    }
    info.memberPhotos = memberPhotos(members);
    return info;
}

QString GroupChatForm::joinWaitsText() const
{
    QString inviterKey;
    if (!core.groupJoinWaits(group->getPersistentId().getByteArray(), &inviterKey)) {
        return QString();
    }
    // The contact whose invitation was taken, while they are one; else a member (rule 9.4).
    const Friend* const inviter =
        inviterKey.isEmpty() ? nullptr : friendList.findFriend(ToxPk(inviterKey));
    return AirStrings::groupJoinWaitsText(inviter ? inviter->getDisplayedName() : QString());
}

QVector<Air::GroupMember> GroupChatForm::shownMembers() const
{
    return Air::withoutTestClients(members, testClients);
}

bool GroupChatForm::managesListNow() const
{
    return !group->isLeft()
           && Air::GroupHiddenList::isManager(
               airRole(core.getGroupSelfRole(static_cast<int>(group->getId()))));
}

bool GroupChatForm::listHiddenFromUs() const
{
    if (!airLocal) {
        return false;
    }
    const QByteArray chatId = group->getPersistentId().getByteArray();
    return Air::GroupHiddenList::hiddenFrom(Air::Community::isCommunity(chatId), managesListNow(),
                                            airLocal->groupHiddenListHeld(chatId));
}

bool GroupChatForm::hidesMember(const QString& memberKey) const
{
    namespace Hidden = Air::GroupHiddenList;
    // A key not of a member's form is nobody's and hides nobody.
    if (!Hidden::isMemberKey(memberKey) || !listHiddenFromUs()) {
        return false;
    }
    const QString key = memberKey.toUpper();
    // Their role as toxcore lists it now: the roster of a conversation not shown may be older.
    const int groupNumber = static_cast<int>(group->getId());
    if (!group->isLeft()) {
        for (const uint32_t peerId : core.getGroupPeerList(groupNumber)) {
            const int peer = static_cast<int>(peerId);
            if (core.getGroupPeerPk(groupNumber, peer).toString() == key) {
                return !Hidden::offersContact(
                    true, Hidden::isManager(airRole(core.getGroupPeerRole(groupNumber, peer))));
            }
        }
    }
    // Else the one kept with them: the roster's, then this device's.
    for (const Air::GroupMember& member : members) {
        if (member.publicKey.toUpper() == key) {
            return !Hidden::offersContact(true, Hidden::isManager(member.role));
        }
    }
    if (airLocal) {
        for (const Air::KnownMember& known : airLocal->knownMembers(groupKey())) {
            if (known.key.toUpper() == key) {
                return !Hidden::offersContact(true, Hidden::isManager(known.role));
            }
        }
    }
    // Nobody with a role known: an ordinary member.
    return true;
}

bool GroupChatForm::writesLinesOf(const ToxPk& member) const
{
    if (Air::GroupHiddenList::writesPeerLines(listHiddenFromUs())) {
        return true;
    }
    // The lines about ourselves are written whatever the list.
    return isSelfKey(member)
           || (!group->isLeft()
               && core.isGroupPreviousSelfKey(static_cast<int>(group->getId()), member));
}

void GroupChatForm::hiddenListChanged()
{
    // What shows of the roster follows at once while the conversation shows, else when it does.
    refreshLater.start();
}

void GroupChatForm::addMemberListLine(const ToxPk& member, bool hidden)
{
    // Rule 26: shown or not with the other service lines of a group (SET-04).
    if (!settings.getShowGroupJoinLeaveMessages()) {
        return;
    }
    const int groupNumber = static_cast<int>(group->getId());
    ToxPk key = member;
    QString name;
    if (key.isEmpty()) {
        // Our own change, by our name in the group, as the members know it.
        key = core.getGroupSelfPublicKey(groupNumber);
        name = Names::sanitizeIncomingName(core.getGroupSelfName(groupNumber));
        if (name.isEmpty()) {
            name = Names::sanitizeIncomingName(core.getUsername());
        }
    } else {
        name = group->resolveToxPk(key);
        // Gone since: the name this device kept with them.
        if (name.trimmed().isEmpty() && airLocal) {
            name = airLocal->knownMemberName(groupKey(), key.toString());
        }
    }
    if (name.trimmed().isEmpty() && !key.isEmpty()) {
        name = Names::keptName(QString(), key.toString(), Names::Role::Member);
    }
    namespace Hidden = Air::GroupHiddenList;
    addSystemInfoMessage(QDateTime::currentDateTime(), SystemMessageType::memberListChanged,
                         Air::withMemberKey(
                             {name, Hidden::lineKey(hidden ? Hidden::Line::Hid : Hidden::Line::Showed),
                              QString()},
                             key));
}

Air::LocalStore::MemberContact GroupChatForm::contactOf(const QString& memberKey) const
{
    if (!airLocal || memberKey.isEmpty()) {
        return Air::LocalStore::MemberContact();
    }
    Air::LocalStore::MemberContact contact = airLocal->memberContact(groupKey(), memberKey);
    // Removed since, they are a member only.
    if (contact.isNull() || !friendList.findFriend(ToxPk(contact.contactKey))) {
        return Air::LocalStore::MemberContact();
    }
    // KHANDAQ (29.11.2026): Copy ID puts the contact's ID as it stands now, which may have come
    // after the exchange (DESIGN-contact-ids.md §2).
    const QString address = airLocal->contactAddress(ToxPk(contact.contactKey));
    if (!address.isEmpty()) {
        contact.address = address;
    }
    return contact;
}

bool GroupChatForm::keptLinkOf(const QString& memberKey) const
{
    if (!airLocal || memberKey.isEmpty()) {
        return false;
    }
    const Air::LocalStore::MemberContact record = airLocal->memberRecord(groupKey(), memberKey);
    // KHANDAQ (inbox #161, docs/DESIGN-group-member-proof.md section 8): only while its contact is
    // one; a claim goes with its contact.
    return Air::MemberProof::keptLine(!record.isNull(), record.confirmed, record.since)
           && friendList.findFriend(ToxPk(record.contactKey));
}

QHash<QString, QPixmap> GroupChatForm::memberPhotos(const QVector<Air::GroupMember>& shown) const
{
    QHash<QString, QPixmap> photos;
    if (!airSource) {
        return photos;
    }
    // The link as kept, whether or not they are a contact now (one added later, or removed since):
    // that is asked at each draw, and a photo that comes tells the form (avatarChanged).
    const auto find = [this](const QString& memberKey) {
        return airLocal ? airLocal->memberContact(groupKey(), memberKey).contactKey : QString();
    };
    for (const Air::GroupMember& member : shown) {
        if (member.isSelf || member.publicKey.isEmpty()) {
            continue;
        }
        const QString contactKey = memberContactCache.contactOf(member.publicKey, find);
        if (contactKey.isEmpty() || !friendList.findFriend(ToxPk(contactKey))) {
            continue;
        }
        const QPixmap photo = airSource->avatar(contactKey);
        if (!photo.isNull()) {
            photos.insert(member.publicKey, photo);
        }
    }
    return photos;
}

QVector<Air::InviteCandidate> GroupChatForm::inviteCandidates() const
{
    // KHANDAQ (29.11.2026, inbox #70): a contact in the group already stays in the list, and
    // cannot be chosen.
    const Air::RosterMembers onRoster = rosterMembers();
    QVector<Air::InviteCandidate> candidates;
    for (Friend* const frnd : friendList.getAllFriends()) {
        Air::InviteCandidate candidate;
        candidate.friendId = static_cast<int>(frnd->getId());
        candidate.publicKey = frnd->getPublicKey().toString();
        candidate.name = frnd->getDisplayedName();
        candidate.online = Status::isOnline(frnd->getStatus());
        candidate.alreadyMember = onRoster.hasContact(
            candidate.publicKey,
            airLocal ? airLocal->contactGroupKey(groupKey(), candidate.publicKey) : QString());
        candidates.append(candidate);
    }
    return candidates;
}

Air::RosterMembers GroupChatForm::rosterMembers() const
{
    // The members toxcore lists and those this device knew (inbox #50), as the dossier shows them.
    return Air::rosterMembers(members, [this](const QString& memberKey) {
        const Air::LocalStore::MemberContact contact = contactOf(memberKey);
        return contact.isNull() ? QString() : contact.contactKey;
    });
}

bool GroupChatForm::isInGroup(const ToxPk& contactKey) const
{
    const QString contact = contactKey.toString();
    return rosterMembers().hasContact(
        contact, airLocal ? airLocal->contactGroupKey(groupKey(), contact) : QString());
}

void GroupChatForm::tellAlreadyMember(QWidget* toastOn, const QString& name)
{
    AirToast::post(toastOn,
                   AirStrings::text(AirText::InviteAlreadyMemberNotice).arg(Names::isolate(name)));
}

void GroupChatForm::applyMemberAction(const Air::GroupMember& member, Air::MemberAction action)
{
    // The peer number may have changed since the menu opened: the key says who it was.
    const int peerId = peerIdOf(member.publicKey);
    // KHANDAQ (GRP-02, docs/GROUP-SETTINGS.md section 7, rule 4): gone meanwhile, nothing is done.
    if (peerId < 0) {
        tellNotHere(member);
        refreshMembers();
        return;
    }
    const int groupNumber = static_cast<int>(group->getId());
    Air::GroupRole role = member.role;
    const bool changesRole = Air::actionRole(action, &role);
    const bool done = changesRole ? core.setGroupPeerRole(groupNumber, peerId, toxRole(role))
                                  : core.kickGroupPeer(groupNumber, peerId);
    refreshMembers();
    if (!done) {
        // An error is never a toast (E21): the operation is the title, what to do under it.
        AirDialog::notice(this,
                          AirStrings::text(changesRole ? AirText::ErrorRoleTitle
                                                       : AirText::ErrorKickTitle),
                          AirStrings::text(AirText::GroupChangeFailed));
        return;
    }
    const QString words = AirStrings::memberActionDone(action, member.name);
    if (!changesRole) {
        // Removing has no undo: the member needs a new invitation.
        AirToast::post(this, words);
        return;
    }
    // A change of role is taken back from the toast for five seconds.
    const Air::GroupMember before = member;
    AirToast::post(this, words, AirStrings::text(AirText::Undo),
                   [this, before] { undoRole(before, before.role); });
}

void GroupChatForm::undoRole(const Air::GroupMember& member, Air::GroupRole role)
{
    const int peerId = peerIdOf(member.publicKey);
    const bool done =
        peerId >= 0 && core.setGroupPeerRole(static_cast<int>(group->getId()), peerId, toxRole(role));
    refreshMembers();
    if (!done) {
        AirDialog::notice(this, AirStrings::text(AirText::ErrorRoleTitle),
                          AirStrings::text(AirText::GroupChangeFailed));
    }
}

void GroupChatForm::setPrivacy(Air::GroupPrivacy privacy)
{
    const Tox_Group_Privacy_State state = privacy == Air::GroupPrivacy::Open
                                              ? TOX_GROUP_PRIVACY_STATE_PUBLIC
                                              : TOX_GROUP_PRIVACY_STATE_PRIVATE;
    const bool done = core.setGroupPrivacyState(static_cast<int>(group->getId()), state);
    // toxcore calls back the other members, not us: the dossier asks it again here.
    refreshMembers();
    if (!done) {
        AirDialog::notice(this, AirStrings::text(AirText::ErrorPrivacyTitle),
                          AirStrings::text(AirText::GroupChangeFailed));
    }
}

void GroupChatForm::tellSetting(bool done, const QString& said)
{
    // toxcore calls back the other members, not us: the dossier asks it again here.
    refreshMembers();
    if (!done) {
        AirDialog::notice(this, AirStrings::text(AirText::ErrorGroupSettingTitle),
                          AirStrings::text(AirText::GroupChangeFailed));
    } else if (!said.isEmpty()) {
        AirToast::post(this, said);
    }
}

void GroupChatForm::setNameInGroup(const QString& name)
{
    const int groupNumber = static_cast<int>(group->getId());
    const bool done = core.setGroupSelfName(groupNumber, name);
    if (done) {
        // Tab completion leaves our own name in the group out (TabCompleter::buildCompletionList).
        group->setSelfName(core.getGroupSelfName(groupNumber));
    }
    // Our row and the field show the name toxcore holds now.
    refreshMembers();
    if (!done) {
        AirDialog::notice(this, AirStrings::text(AirText::ErrorGroupSelfNameTitle),
                          AirStrings::text(AirText::GroupChangeFailed));
        return;
    }
    AirToast::post(this, AirStrings::text(AirText::YouSaved));
}

void GroupChatForm::inviteContacts(const QVector<Air::InviteCandidate>& chosen)
{
    tellInvites(this, this,
                sendInvites(core, airLocal, group->getId(), group->getPersistentId(), chosen));
}

Air::InviteTally GroupChatForm::sendInvites(Core& core, AirLocal* local, uint32_t groupNumber,
                                            const GroupId& groupId,
                                            const QVector<Air::InviteCandidate>& chosen)
{
    Air::InviteTally tally;
    const QString groupKey = groupId.toString();
    for (const Air::InviteCandidate& candidate : chosen) {
        if (!candidate.canInvite()) {
            ++tally.refused;
            continue;
        }
        switch (core.inviteToGroup(static_cast<uint32_t>(candidate.friendId),
                                   static_cast<int>(groupNumber))) {
        case Core::GroupInviteResult::Sent:
            ++tally.sent;
            if (local) {
                // One kept from before goes too: it has just been sent.
                local->dropOutgoingInvite(candidate.publicKey, groupKey);
            }
            break;
        case Core::GroupInviteResult::Later:
            if (local) {
                local->keepOutgoingInvite(candidate.publicKey, groupKey);
                ++tally.later;
            } else {
                ++tally.refused;
            }
            break;
        case Core::GroupInviteResult::Refused:
            ++tally.refused;
            break;
        }
    }
    return tally;
}

void GroupChatForm::tellInvites(QWidget* toastOn, QWidget* dialogOn, const Air::InviteTally& tally)
{
    if (tally.refused > 0) {
        AirDialog::notice(dialogOn,
                          AirStrings::text(tally.sent + tally.later == 0
                                               ? AirText::ErrorInviteTitle
                                               : AirText::ErrorInviteSomeTitle),
                          AirStrings::text(AirText::InviteRetry));
        return;
    }
    QStringList said;
    if (tally.sent > 0) {
        said.append(AirStrings::text(AirText::InviteSent, tally.sent));
    }
    if (tally.later > 0) {
        said.append(AirStrings::text(AirText::InviteLater, tally.later));
    }
    if (!said.isEmpty()) {
        // A line each, which reads the same in every language; the toast wraps.
        AirToast::post(toastOn, said.join(QLatin1Char('\n')));
    }
}

void GroupChatForm::askToWrite()
{
    // The founder alone, or the moderators and the founder, online first.
    const QVector<Air::GroupMember> asked =
        Air::askable(members, right == Air::ComposeRight::FounderOnly);
    if (asked.isEmpty()) {
        return;
    }
    if (asked.size() == 1) {
        showPrivate(asked.first().name, asked.first().publicKey);
        return;
    }
    QMenu chooser(this);
    QAction* const heading = chooser.addAction(AirStrings::text(AirText::GroupAskChoose));
    heading->setEnabled(false);
    chooser.addSeparator();
    QVector<QAction*> actions;
    for (const Air::GroupMember& member : asked) {
        actions.append(
            // A menu reads "&" as the mark of a shortcut: doubled, it is the character.
            chooser.addAction(AirStrings::text(AirText::GroupMemberStatus)
                                  .arg(Names::isolate(member.name)
                                           .replace(QLatin1Char('&'), QStringLiteral("&&")),
                                       AirStrings::groupMemberStatusText(member))));
    }
    // Over the button that asked, from its start edge; the keyboard reaches it as well.
    auto* const button =
        composer->findChild<QAbstractButton*>(QStringLiteral("composerReadOnlyAction"));
    QPoint at = QCursor::pos();
    if (button) {
        const QRect rect = button->rect();
        at = button->mapToGlobal(layoutDirection() == Qt::RightToLeft ? rect.topRight()
                                                                      : rect.topLeft());
        at.ry() -= chooser.sizeHint().height();
    }
    QAction* const picked = chooser.exec(at);
    const int index = actions.indexOf(picked);
    if (index >= 0) {
        showPrivate(asked.at(index).name, asked.at(index).publicKey);
    }
}

void GroupChatForm::showPrivate(const QString& name, const QString& peerKey)
{
    if (peerKey.isEmpty()) {
        return;
    }
    dossier->close();
    privateThread->showMember(name, peerKey);
    privateThread->setContact(!contactOf(peerKey).isNull());
    // KHANDAQ (task 46, GRP-31, rule 22): no Add to contacts for whom the list hides from us.
    privateThread->setContactOffered(!hidesMember(peerKey));
    privateThread->setLines(privateLinesShown(peerKey));
    refreshPrivateRight();
    privateThread->open();
    privateThread->focusField();
}

void GroupChatForm::setMemberHidden(const Air::GroupMember& member, bool hidden)
{
    if (member.publicKey.isEmpty()) {
        return;
    }
    // KHANDAQ (GRP-09, 10.12.2026): their messages are kept and not shown, their voice not played,
    // in every group (docs/DESIGN-group-mentions-hidden.md section 3).
    QStringList hiddenMembers = Air::withoutHiddenKey(settings.getHiddenMembers(), member.publicKey);
    if (hidden) {
        hiddenMembers.append(member.publicKey);
    }
    settings.setHiddenMembers(hiddenMembers);
    AirToast::post(this, AirStrings::text(hidden ? AirText::GroupMemberHidden
                                                 : AirText::GroupMemberShown)
                             .arg(Names::isolate(member.name)));
}

QVector<Air::LocalStore::PrivateLine> GroupChatForm::privateLinesShown(const QString& peerKey) const
{
    if (!airLocal) {
        return {};
    }
    QVector<Air::LocalStore::PrivateLine> lines = airLocal->privateLines(groupKey(), peerKey);
    // KHANDAQ (GRP-09, 10.12.2026): a member hidden here: theirs are kept and not shown, ours
    // stay (docs/DESIGN-group-mentions-hidden.md 3.3 rule 1).
    if (settings.getHiddenMembers().contains(peerKey.toUpper())) {
        lines.erase(std::remove_if(lines.begin(), lines.end(),
                                   [](const Air::LocalStore::PrivateLine& line) {
                                       return !line.ours;
                                   }),
                    lines.end());
    }
    return lines;
}

void GroupChatForm::refreshPrivateRight()
{
    // An observer still reads what a moderator writes to them, but cannot answer.
    privateThread->setWritable(selfRole != Air::GroupRole::Observer,
                               AirStrings::text(AirText::GroupObserverNoPrivate));
}

void GroupChatForm::sendPrivate(const QString& peerKey, const QString& text)
{
    if (selfRole == Air::GroupRole::Observer) {
        refreshPrivateRight();
        return;
    }
    if (peerKey.size() != ToxPk::numHexChars) {
        privateThread->failed();
        return;
    }
    // KHANDAQ (UX-1, 03.12.2026, #110): while our own node is not online, or before the members
    // came back after it, the message waits on this computer, in transit, and goes then
    // (sendWaitingPrivate): toxcore counts a member confirmed for up to 58 s after the network
    // goes, and took it for nobody. One to a member we have one waiting for waits behind it.
    if (airLocal) {
        bool behind = false;
        for (const Air::LocalStore::PrivateLine& line : airLocal->waitingPrivateLines(groupKey())) {
            behind = behind || line.peerKey == Air::LocalStore::normalizedKey(peerKey);
        }
        if (behind || !privateReturn.settled(privateClock.elapsed())) {
            airLocal->addPrivateLine(groupKey(), peerKey, true, text, true);
            privateThread->sent();
            personSent();
            return;
        }
    }
    // KHANDAQ (29.11.2026, P0): to the key; Core finds the member's number under its lock, right
    // before the send (Core::sendGroupPrivateMessage).
    if (!core.sendGroupPrivateMessage(static_cast<int>(group->getId()), ToxPk(peerKey), text)) {
        privateThread->failed();
        return;
    }
    // toxcore keeps no copy: this device does.
    if (airLocal) {
        airLocal->addPrivateLine(groupKey(), peerKey, true, text);
    }
    privateThread->sent();
    // KHANDAQ (26.11.2026): it stands in the feed too, as ours and private to them.
    emit privateMessageSent(group->getPersistentId(), peerKey, privateThread->peerName(), text);
    personSent();
}

void GroupChatForm::followPrivateReturn(int confirmed)
{
    const qint64 nowMs = privateClock.elapsed();
    privateReturn.setOnline(Air::nodeOnline(selfNetwork), nowMs);
    if (confirmed >= 0) {
        privateReturn.setMembers(confirmed, nowMs);
    }
    const qint64 left = privateReturn.leftMs(nowMs);
    if (left < 0) {
        privateSettle.stop();
        return;
    }
    if (left > 0) {
        privateSettle.start(static_cast<int>(left));
        return;
    }
    privateSettle.stop();
    sendWaitingPrivate();
}

void GroupChatForm::sendWaitingPrivate()
{
    if (!airLocal || selfRole == Air::GroupRole::Observer) {
        return;
    }
    QSet<QString> held;
    for (const Air::LocalStore::PrivateLine& line : airLocal->waitingPrivateLines(groupKey())) {
        if (held.contains(line.peerKey)) {
            continue;
        }
        const Air::GroupMember* listed = nullptr;
        for (const Air::GroupMember& member : members) {
            if (member.listed && !member.isSelf
                && Air::LocalStore::normalizedKey(member.publicKey) == line.peerKey) {
                listed = &member;
                break;
            }
        }
        // Not listed now, or gone: it waits for them, and those after it behind it.
        if (!listed
            || !core.sendGroupPrivateMessage(static_cast<int>(group->getId()),
                                             ToxPk(line.peerKey), line.text)) {
            held.insert(line.peerKey);
            continue;
        }
        const QString name = listed->name;
        airLocal->privateLineWent(line);
        // It stands in the feed now, as one sent at once does.
        emit privateMessageSent(group->getPersistentId(), line.peerKey, name, line.text);
    }
}

void GroupChatForm::onTitleChanged(const QString& author, const QString& title,
                                   const ToxPk& authorKey)
{
    if (author.isEmpty()) {
        return;
    }

    const QDateTime curTime = QDateTime::currentDateTime();
    // KHANDAQ (30.11.2026, owner task 9): with the key of who renamed it, which their name opens.
    addSystemInfoMessage(curTime, SystemMessageType::titleChanged,
                         Air::withMemberKey({author, title}, authorKey));
}

void GroupChatForm::onScreenshotClicked()
{
    // Unsupported
}

void GroupChatForm::onAttachClicked()
{
    const QStringList paths = QFileDialog::getOpenFileNames(window(), tr("Send a file"),
                                                            QDir::homePath(), QString(), nullptr);
    askToSendFiles(paths);
}

void GroupChatForm::onPasteFiles(const QStringList& paths)
{
    askToSendFiles(paths);
}

void GroupChatForm::askToSendFiles(const QStringList& paths)
{
    if (right != Air::ComposeRight::Write) {
        return;
    }
    offerFiles(paths);
}

void GroupChatForm::sendPreparedFiles(const QStringList& paths)
{
    const QPointer<GroupChatForm> self(this);
    const auto toGroup = [self, paths] {
        if (GroupChatForm* const form = self.data()) {
            form->sendFilesToGroup(paths);
        }
    };
    if (right == Air::ComposeRight::Write
        && askLongSend(paths, QString(), false, Air::LargeFiles::groupSendCapBytes, toGroup)) {
        return;
    }
    sendFilesToGroup(paths);
}

void GroupChatForm::sendPreparedAlbum(const QStringList& paths, const QString& caption,
                                      bool asAlbum)
{
    if (right != Air::ComposeRight::Write) {
        return;
    }
    const QPointer<GroupChatForm> self(this);
    const auto toGroup = [self, paths, caption, asAlbum] {
        if (GroupChatForm* const form = self.data()) {
            form->sendAlbumToGroup(paths, caption, asAlbum);
        }
    };
    if (askLongSend(paths, caption, asAlbum, Air::LargeFiles::groupSendCapBytes, toGroup)) {
        return;
    }
    sendAlbumToGroup(paths, caption, asAlbum);
}

void GroupChatForm::sendForwardedWithLine(const QStringList& paths, const QString& line,
                                          bool asAlbum)
{
    if (right != Air::ComposeRight::Write) {
        return;
    }
    const QPointer<GroupChatForm> self(this);
    const auto toGroup = [self, paths, line, asAlbum] {
        if (GroupChatForm* const form = self.data()) {
            form->sendAlbumToGroup(paths, line, asAlbum, true);
        }
    };
    if (askLongSend(paths, line, asAlbum, Air::LargeFiles::groupSendCapBytes, toGroup)) {
        return;
    }
    sendAlbumToGroup(paths, line, asAlbum, true);
}

bool GroupChatForm::askLongSend(const QStringList& paths, const QString& caption, bool asAlbum,
                                qint64 groupCap, std::function<void()> toGroup)
{
    QVector<qint64> sizes;
    sizes.reserve(paths.size());
    for (const QString& path : paths) {
        const QFileInfo info(path);
        sizes.append(info.isFile() ? info.size() : 0);
    }
    const Air::LargeFiles::LongSendPlan plan =
        Air::LargeFiles::longSendPlan(sizes, groupCap, Air::LargeFiles::capBytes);
    if (plan.bytes <= 0) {
        return false;
    }
    // KHANDAQ (task 24, D2): it asks by the time it takes, so the members it goes to now and
    // whether one is reached over a relay (the pace of the group's files, Air::UploadPace) are read
    // for every send.
    const Core::GroupSendPace pace = core.groupSendPace(static_cast<int>(group->getId()));
    if (!plan.asks(pace.members, pace.relayed)) {
        return false;
    }
    const qint64 seconds = Air::LargeFiles::longSendSeconds(plan.bytes, pace.members, pace.relayed);
    const QLocale locale = Translator::locale();
    QStringList words;
    if (paths.size() == 1) {
        words.append(AirStrings::text(AirStrings::Text::FileNameAndSize)
                         .arg(Names::isolate(QFileInfo(paths.first()).fileName()),
                              AirStrings::byteSizeText(plan.bytes, locale)));
    }
    words.append(AirStrings::longSendTimeText(seconds));
    if (!plan.fitsPerson) {
        words.append(AirStrings::text(AirStrings::Text::LongSendPersonalLimit)
                         .arg(AirStrings::byteSizeText(Air::fileLimitShownBytes, locale)));
    }
    AirDialog* const dialog = AirDialog::confirm(
        this, AirStrings::text(AirStrings::Text::LongSendTitle), words.join(QLatin1Char('\n')),
        AirStrings::text(AirStrings::Text::ComposeSend), AirDialog::Verb::Ink, std::move(toGroup));
    if (dialog == nullptr) {
        // As a question that cannot show: nothing is sent.
        return true;
    }
    if (plan.fitsPerson) {
        const QPointer<GroupChatForm> self(this);
        dialog->addChoice(AirStrings::text(AirStrings::Text::LongSendPersonal),
                          [self, paths, caption, asAlbum] {
                              if (GroupChatForm* const form = self.data()) {
                                  emit form->personalSendAsked(paths, caption, asAlbum);
                              }
                          });
    }
    return true;
}

void GroupChatForm::sendCircle(const QString& path, const QByteArray& tag)
{
    if (right != Air::ComposeRight::Write) {
        return;
    }
    const QFileInfo info(path);
    QStringList refusals;
    if (!info.isFile() || !info.isReadable() || info.size() <= 0) {
        refusals.append(
            AirStrings::text(AirStrings::Text::FileUnreadable).arg(Names::isolate(info.fileName())));
    } else {
        QString replyHeader = fileReplyHeader();
        if (!core.queueGroupAlbumItem(group->getId(), info.fileName(), path, replyHeader, tag,
                                      sentNowMs())) {
            refusals.append(AirStrings::text(AirStrings::Text::FileGroupNotConnected));
        } else {
            if (!replyHeader.isEmpty()) {
                fileReplySent();
            }
            personSent();
        }
    }
    sayFilesNotSent(refusals);
}

bool GroupChatForm::offersCircles() const
{
    return true;
}

void GroupChatForm::sendAlbumToGroup(const QStringList& paths, const QString& caption,
                                     bool asAlbum, bool forwardLine)
{
    if (right != Air::ComposeRight::Write) {
        return;
    }
    const QString words = caption.trimmed();
    // The checks of sendFilesToGroup, so that the album is made of the files that go.
    QStringList going;
    QStringList names;
    for (const QString& path : paths) {
        const QFileInfo info(path);
        if (info.isFile() && info.isReadable() && info.size() > 0
            && info.size() <= Air::LargeFiles::groupSendCapBytes) {
            going.append(path);
            names.append(info.fileName());
        }
    }
    Air::Album::Plan album = asAlbum && going.size() == paths.size()
                                 ? Air::Album::plan(names, words)
                                 : Air::Album::Plan();
    if (forwardLine && !album.itemIds.isEmpty()) {
        // KHANDAQ (inbox #171, DESIGN-forward-multi.md 5.1): a forwarded album says so in its
        // tags, its caption its line.
        for (QByteArray& item : album.itemIds) {
            item = Air::FileLine::forwardedAlbum(item);
        }
        album.captionId = Air::FileLine::forwardedAlbum(album.captionId);
    } else if (forwardLine && going.size() == 1 && paths.size() == 1) {
        // A forwarded file alone, under the forward tag of a new forward id, through the queue of
        // the group's files as an album's item goes; its line, the first text of ours after it,
        // after its offer.
        const QByteArray forwardId = Air::FileLine::newForwardId();
        const QByteArray tag = Air::FileLine::makeTag(forwardId, Air::FileLine::fileIndex);
        QString replyHeader = fileReplyHeader();
        if (!core.queueGroupAlbumItem(group->getId(), names.first(), going.first(), replyHeader,
                                      tag, sentNowMs())) {
            sayFilesNotSent({AirStrings::text(AirStrings::Text::FileGroupNotConnected)});
            return;
        }
        if (!replyHeader.isEmpty()) {
            fileReplySent();
        }
        messageDispatcher.sendAlbumCaption(
            words, Air::FileLine::makeTag(forwardId, Air::FileLine::lineIndex), tag);
        personSent();
        return;
    }
    if (album.itemIds.isEmpty()) {
        // Each a file of its own, as before, and the words after the last, as the words of a Send
        // that took files wait for its offer (captionFile).
        captionFile.clear();
        if (sendFilesToGroup(paths) && !words.isEmpty()) {
            messageDispatcher.sendCaption(false, words, captionFile);
        }
        captionFile.clear();
        return;
    }

    // DESIGN-media-albums.md 2.5: every item through the queue of the group's files, the small
    // ones too, in the order of its index, under its tag; the reply rides on item 0, and the
    // caption goes after the offer of the last item.
    QString replyHeader = fileReplyHeader();
    QStringList refusals;
    bool sentAny = false;
    for (int i = 0; i < going.size(); ++i) {
        if (!core.queueGroupAlbumItem(group->getId(), album.names.at(i), going.at(i), replyHeader,
                                      album.itemIds.at(i), sentNowMs())) {
            refusals.append(AirStrings::text(AirStrings::Text::FileGroupNotConnected));
            continue;
        }
        sentAny = true;
        if (!replyHeader.isEmpty()) {
            replyHeader.clear();
            fileReplySent();
        }
    }
    if (sentAny && !album.captionId.isEmpty()) {
        messageDispatcher.sendAlbumCaption(words, album.captionId, album.itemIds.last());
    }
    // KHANDAQ (sounds, 29.11.2026): the files chosen at once are one send.
    if (sentAny) {
        personSent();
    }
    sayFilesNotSent(refusals);
}

/**
 * @brief Send local files into the NGC group. NGC file transfers are a single
 * custom packet limited to NGC_GROUP_FILE_MAX_BYTES, so images are recompressed
 * to fit and oversized non-image files are rejected with an error popup.
 */
bool GroupChatForm::sendFilesToGroup(const QStringList& paths)
{
    if (right != Air::ComposeRight::Write) {
        // Who may not write may not send files either, and the bar under the conversation says
        // why: the attachment is not offered and a dropped file is not taken.
        return false;
    }
    // Every refusal is said, in one dialog for all the files chosen.
    const QString code = settings.getTranslation();
    const QLocale locale = code.isEmpty() ? QLocale::system() : QLocale(code);
    QStringList refusals;
    // KHANDAQ (28.11.2026): the reply that waits goes with the first file that goes (0x45).
    QString replyHeader = fileReplyHeader();
    bool sentAny = false;
    const auto went = [this, &replyHeader, &sentAny] {
        sentAny = true;
        if (!replyHeader.isEmpty()) {
            replyHeader.clear();
            fileReplySent();
        }
    };
    for (const QString& path : paths) {
        const QFileInfo info(path);
        if (!info.isFile() || !info.isReadable()) {
            refusals.append(AirStrings::text(AirStrings::Text::FileUnreadable)
                                .arg(Names::isolate(info.fileName())));
            continue;
        }

        if (info.size() <= 0) {
            refusals.append(AirStrings::text(AirStrings::Text::FileEmpty)
                                .arg(Names::isolate(info.fileName())));
            continue;
        }
        // KHANDAQ (task 14, docs/LARGE-FILES.md section 3): a group takes 200 MB until v2 goes.
        if (info.size() > Air::LargeFiles::groupSendCapBytes) {
            refusals.append(AirStrings::fileTooLargeText(info.fileName(), info.size(),
                                                         Air::groupFileLimitShownBytes, locale));
            continue;
        }

        QString sendName = sendNameOf(path);
        QByteArray payload;

        if (info.size() <= static_cast<qint64>(NGC_SINGLE_PKT_MAX_FILESIZE)) {
            QFile in(path);
            if (!in.open(QIODevice::ReadOnly)) {
                refusals.append(
                    AirStrings::text(AirStrings::Text::FileUnreadable)
                        .arg(Names::isolate(info.fileName())));
                continue;
            }
            payload = in.readAll();
        } else {
            // KHANDAQ (inbox #44, #47): its BEGIN goes from the loop of the node, in its turn, and
            // the words of this Send wait for the last file's (captionFile).
            QByteArray queued;
            if (!core.sendGroupFileFromPath(group->getId(), sendName, path, replyHeader,
                                            &queued, sentNowMs())) {
                refusals.append(AirStrings::text(AirStrings::Text::FileGroupNotConnected));
            } else {
                went();
                captionFile = queued;
            }
            continue;
        }

        if (payload.isEmpty()) {
            refusals.append(AirStrings::text(AirStrings::Text::FileUnreadable)
                                .arg(Names::isolate(info.fileName())));
            continue;
        }

        QByteArray queued;
        if (!core.sendGroupFile(group->getId(), sendName, path, payload, replyHeader,
                                &queued, sentNowMs())) {
            refusals.append(AirStrings::text(AirStrings::Text::FileGroupNotConnected));
        } else {
            went();
            // It went in its one packet, and the words after it come after it; or it waits for
            // a member of the group, and they wait for it.
            captionFile = queued;
        }
    }
    // KHANDAQ (sounds, 29.11.2026): the files chosen at once are one send.
    if (sentAny) {
        personSent();
    }
    sayFilesNotSent(refusals);
    return sentAny;
}

qint64 GroupChatForm::sentNowMs()
{
    return messageDispatcher.nextEntryTime().toMSecsSinceEpoch();
}

/**
 * @brief Recompress an image so the encoded size fits the NGC packet limit.
 * Returns an empty array if the file is not a readable image or cannot be
 * shrunk enough.
 */
QByteArray GroupChatForm::compressImageForGroup(const QString& path, QString* sendName) const
{
    QImageReader reader(path);
    if (!reader.canRead()) {
        return {};
    }
    QImage image = reader.read();
    if (image.isNull()) {
        return {};
    }

    const int dims[] = {1280, 960, 800, 640, 480, 320, 240};
    const int qualities[] = {80, 70, 60, 50, 40, 30};

    for (int dim : dims) {
        QImage scaled = (image.width() > dim || image.height() > dim)
                            ? image.scaled(dim, dim, Qt::KeepAspectRatio, Qt::SmoothTransformation)
                            : image;
        for (int quality : qualities) {
            QByteArray out;
            QBuffer buffer(&out);
            buffer.open(QIODevice::WriteOnly);
            if (!scaled.save(&buffer, "JPEG", quality)) {
                return {};
            }
            if (out.size() <= static_cast<int>(NGC_SINGLE_PKT_MAX_FILESIZE)) {
                if (sendName != nullptr) {
                    *sendName = QFileInfo(path).completeBaseName() + QStringLiteral(".jpg");
                }
                return out;
            }
        }
    }
    return {};
}

// KHANDAQ (30.11.2026, owner task 9): each row keeps the key of the member it names, which their
// name in it opens (Air::systemRowKey).
void GroupChatForm::onUserJoined(const ToxPk& user, const QString& name)
{
    // KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 23): not while the list is hidden
    // from us, but of a key of ours.
    if (settings.getShowGroupJoinLeaveMessages() && writesLinesOf(user)) {
        addSystemInfoMessage(QDateTime::currentDateTime(), SystemMessageType::userJoinedGroup,
                             Air::withMemberKey({name}, user));
    }
    refreshLater.start();
}

void GroupChatForm::onUserLeft(const ToxPk& user, const QString& name)
{
    if (settings.getShowGroupJoinLeaveMessages() && writesLinesOf(user)) {
        addSystemInfoMessage(QDateTime::currentDateTime(), SystemMessageType::userLeftGroup,
                             Air::withMemberKey({name}, user));
    }
    refreshLater.start();
}

void GroupChatForm::onPeerNameChanged(const ToxPk& peer, const QString& oldName, const QString& newName)
{
    // KHANDAQ (task 19A, 03.12.2026): a new name is a system message of the group, as a join or a
    // leave is: the same switch shows it or not.
    if (settings.getShowGroupJoinLeaveMessages() && writesLinesOf(peer)) {
        addSystemInfoMessage(QDateTime::currentDateTime(), SystemMessageType::peerNameChanged,
                             Air::withMemberKey({oldName, newName}, peer));
    }
    refreshLater.start();
}

void GroupChatForm::dragEnterEvent(QDragEnterEvent* ev)
{
    // A drop that would be refused is not taken: the pointer says so where it is, and the bar
    // under the conversation says why for one who may not write (E21).
    if (ev->mimeData()->hasUrls()) {
        if (right != Air::ComposeRight::Write) {
            return;
        }
        for (const QUrl& url : ev->mimeData()->urls()) {
            // A file, or a web address for the field (beta ideas 2026-11-20).
            if (url.isValid()) {
                ev->acceptProposedAction();
                return;
            }
        }
    }
    if (!ev->mimeData()->hasFormat("toxPk")) {
        return;
    }
    ToxPk toxPk{ev->mimeData()->data("toxPk")};
    Friend* frnd = friendList.findFriend(toxPk);
    // KHANDAQ (0.2.60): a contact offline now is taken too; their invitation waits for them.
    if (frnd)
        ev->acceptProposedAction();
}

void GroupChatForm::dropEvent(QDropEvent* ev)
{
    if (ev->mimeData()->hasUrls()) {
        QStringList paths;
        QStringList addresses;
        for (const QUrl& url : ev->mimeData()->urls()) {
            if (url.isLocalFile()) {
                paths.append(url.toLocalFile());
            } else if (url.isValid()) {
                // KHANDAQ (beta ideas 2026-11-20): a web address goes into the field, as in a
                // chat with a person.
                addresses.append(url.toString());
            }
        }
        if (!paths.isEmpty() || !addresses.isEmpty()) {
            if (right == Air::ComposeRight::Write) {
                putAddressesInField(addresses);
            }
            askToSendFiles(paths);
            return;
        }
    }
    if (!ev->mimeData()->hasFormat("toxPk")) {
        return;
    }
    ToxPk toxPk{ev->mimeData()->data("toxPk")};
    Friend* frnd = friendList.findFriend(toxPk);
    if (!frnd)
        return;

    // KHANDAQ (29.11.2026, inbox #70): one in the group already is not invited again.
    if (isInGroup(frnd->getPublicKey())) {
        tellAlreadyMember(this, frnd->getDisplayedName());
        return;
    }
    // A contact dropped on the conversation is invited, and the toast says how it went: sent, or
    // kept until they are online.
    Air::InviteCandidate candidate;
    candidate.friendId = static_cast<int>(frnd->getId());
    candidate.publicKey = frnd->getPublicKey().toString();
    candidate.name = frnd->getDisplayedName();
    candidate.online = Status::isOnline(frnd->getStatus());
    inviteContacts({candidate});
}

void GroupChatForm::onMicMuteToggle()
{
    if (audioInputFlag) {
        CoreAV* av = core.getAv();
        const bool oldMuteState = av->isGroupCallInputMuted(group);
        const bool newMute = !oldMuteState;
        av->muteCallInput(group, newMute);
        headWidget->updateMuteMicButton(inCall, newMute);
    }
}

void GroupChatForm::onVolMuteToggle()
{
    if (audioOutputFlag) {
        CoreAV* av = core.getAv();
        const bool oldMuteState = av->isGroupCallOutputMuted(group);
        const bool newMute = !oldMuteState;
        av->muteCallOutput(group, newMute);
        headWidget->updateMuteVolButton(inCall, newMute);
    }
}

void GroupChatForm::onCallClicked()
{
    CoreAV* av = core.getAv();

    if (!inCall) {
        joinGroupCall();
    } else {
        leaveGroupCall();
    }

    headWidget->updateCallButtons(true, inCall);

    const bool inMute = av->isGroupCallInputMuted(group);
    headWidget->updateMuteMicButton(inCall, inMute);

    const bool outMute = av->isGroupCallOutputMuted(group);
    headWidget->updateMuteVolButton(inCall, outMute);
}

void GroupChatForm::keyPressEvent(QKeyEvent* ev)
{
    // Push to talk (CTRL+P), while the keys are held (AirPushToTalk).
    if (inCall && audioInputFlag && pushToTalk.isStart(*ev)) {
        setPushToTalk(pushToTalk.start(core.getAv()->isGroupCallInputMuted(group)));
    }

    if (msgEdit->hasFocus())
        return;
}

void GroupChatForm::keyReleaseEvent(QKeyEvent* ev)
{
    // Push to talk (CTRL+P): letting go of P or Ctrl ends it.
    setPushToTalk(pushToTalk.release(*ev));

    if (msgEdit->hasFocus())
        return;
}

void GroupChatForm::setPushToTalk(AirPushToTalk::Mic mic)
{
    if (mic == AirPushToTalk::Mic::Keep || !inCall || !audioInputFlag) {
        return;
    }
    const bool mute = mic == AirPushToTalk::Mic::Off;
    core.getAv()->muteCallInput(group, mute);
    headWidget->updateMuteMicButton(inCall, mute);
}

void GroupChatForm::retranslateUi()
{
    // The limit is said before a file is chosen, in the paperclip and the attach menu.
    const QString code = settings.getTranslation();
    const QString limit =
        AirStrings::groupFileLimitText(code.isEmpty() ? QLocale::system() : QLocale(code));
    fileButton->setToolTip(limit);
    setAttachLimit(limit);
    reportAction->setText(AirStrings::text(AirText::MessageReport));
    refreshMembers();
}

void GroupChatForm::prepareChatMenu(QPoint globalPos)
{
    ChatLogIdx idx{0};
    reportAction->setVisible(chatWidget->entryAtGlobalPos(globalPos, idx) && prepareReport(idx));
}

bool GroupChatForm::isSelfKey(const ToxPk& key) const
{
    if (key.isEmpty()) {
        return false;
    }
    // Our own entries carry the key of our profile; a group knows us by a key of its own too.
    const ToxPk groupSelf = core.getGroupSelfPublicKey(static_cast<int>(group->getId()));
    return key == core.getSelfPublicKey() || (!groupSelf.isEmpty() && key == groupSelf);
}

Air::ForwardWhere GroupChatForm::forwardsFrom() const
{
    return Air::ForwardWhere::Group;
}

QString GroupChatForm::forwardGroupTitle() const
{
    // Shown display-safe (NAMES.md §8); the header isolates it.
    return group->getDisplayedName();
}

GenericChatForm::ReplyAuthor GroupChatForm::replyAuthorOf(const ChatLogItem& item) const
{
    const int groupNumber = static_cast<int>(group->getId());
    ReplyAuthor author;
    if (isSelfKey(item.getSender())) {
        // The members know us by the key the group gave us and by our name in it (refreshMembers).
        author.self = true;
        author.key = core.getGroupSelfPublicKey(groupNumber);
        Air::GroupMember self;
        for (const Air::GroupMember& member : members) {
            if (member.isSelf) {
                self = member;
                break;
            }
        }
        // KHANDAQ (names, 30.11.2026): our name in it, not the name shown, which may be a
        // fallback label or carry the end of our key (NAMES.md §5.2, §5.5).
        author.name = self.handleName.isEmpty() ? core.getUsername() : self.handleName;
        return author;
    }
    author.key = item.getSender();
    // Their name in the group, which every member knows, not the one this device gives a contact.
    // KHANDAQ (names, 30.11.2026): cleaned, and never the fallback label (NAMES.md §5.2).
    const int peerId = peerIdOf(author.key.toString());
    const QString peerName = Names::cleanIncomingName(
        peerId >= 0 ? core.getGroupPeerName(groupNumber, peerId) : QString());
    author.name = peerName.isEmpty()
                      ? Names::keptCleanName(item.getDisplayName(), author.key.toString())
                      : peerName;
    return author;
}

bool GroupChatForm::canReactTo(ChatLogIdx idx) const
{
    // A text by the 4-byte id toxcore gave it, a file by its 32-byte id.
    constexpr int textIdBytes = 4;
    constexpr int fileIdBytes = 32;
    Air::MessageEffect::Anchor anchor = Air::MessageEffect::Anchor::Text;
    QByteArray id;
    // KHANDAQ (MSG-45): the one rule of the bar of the menu and of a double click.
    using Line = Air::QuickReaction::Line;
    Line line = reactionLineOf(idx, Line::Chat::Group);
    // KHANDAQ (GRP-19): nothing goes to a group we left.
    line.role = group->isLeft()                        ? Line::Role::Left
                : selfRole == Air::GroupRole::Observer ? Line::Role::Observer
                                                       : Line::Role::Member;
    const bool anchored = reactionAnchorOf(idx, &anchor, &id);
    const int idBytes = anchor == Air::MessageEffect::Anchor::Text ? textIdBytes : fileIdBytes;
    line.hasId = anchored && id.size() == idBytes && !replyAuthorOf(chatLog.at(idx)).key.isEmpty();
    line.groupPrivate = !chatLog.privateEntry(idx).isNull();
    return Air::QuickReaction::takes(line);
}

void GroupChatForm::reactTo(ChatLogIdx idx, const QString& emoji)
{
    Air::MessageEffect::Anchor anchor = Air::MessageEffect::Anchor::Text;
    QByteArray id;
    if (!canReactTo(idx) || !reactionAnchorOf(idx, &anchor, &id)) {
        return;
    }
    // The members know whose it is by its key in the group, ours too.
    const QByteArray author = replyAuthorOf(chatLog.at(idx)).key.getByteArray();
    QString own;
    if (!chatLog.toggleOwnReaction(idx, emoji, &own)) {
        return;
    }
    // KHANDAQ (01.12.2026): each of ours on a message goes after the one before it, two quick taps
    // in one second too: the members keep the newest of each member by its time. Only a time not
    // older than now still counts, so the others go once there are a few.
    constexpr int reactionsSentLimit = 64;
    const quint32 now = static_cast<quint32>(QDateTime::currentSecsSinceEpoch());
    const quint32 time = Air::nextReactionTime(reactionsSentAt.value(id), now);
    if (reactionsSentAt.size() >= reactionsSentLimit) {
        for (auto it = reactionsSentAt.begin(); it != reactionsSentAt.end();) {
            if (it.value() < now) {
                it = reactionsSentAt.erase(it);
            } else {
                ++it;
            }
        }
    }
    reactionsSentAt.insert(id, time);
    const QByteArray packet =
        Air::groupReactionPacket(anchor, id, author, time, own, !own.isEmpty());
    if (packet.isEmpty() || !core.sendGroupCustomPacket(static_cast<int>(group->getId()), packet)) {
        qDebug() << "Our reaction did not go to group" << group->getId();
        return;
    }
    if (!own.isEmpty()) {
        // The anchor as the packet carries it: a text's id, big-endian, then zeros to 32 bytes.
        QByteArray anchor32 = id;
        anchor32.append(QByteArray(qMax(0, 32 - anchor32.size()), '\0'));
        const ChatLogItem& item = chatLog.at(idx);
        const bool file = anchor == Air::MessageEffect::Anchor::File;
        emit groupReactionAdded(author, anchor32, own,
                                file ? Air::PushPreview::fileKind(item.getContentAsFile().file.fileName)
                                     : QStringLiteral("text"),
                                file ? QString()
                                     : Air::plainMessageBody(item.getContentAsMessage().message.content).trimmed());
    }
}

bool GroupChatForm::canEdit(ChatLogIdx idx) const
{
    return editWayOf(idx) != Air::EditWay::None;
}

Air::EditWay GroupChatForm::editWayOf(ChatLogIdx idx) const
{
    if (right != Air::ComposeRight::Write || selfRole == Air::GroupRole::Observer
        || idx < chatLog.getFirstIdx() || idx >= chatLog.getNextIdx()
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
    case MessageState::pending: {
        const auto* const history = qobject_cast<const ChatHistory*>(&chatLog);
        state = history && history->waitsUnsent(idx) ? State::Queued : State::Left;
        break;
    }
    }
    // The 4-byte id toxcore gave the text.
    constexpr int textIdBytes = 4;
    return editWayOfText(idx, Air::EditFacts::Chat::Group, state, textIdBytes);
}

bool GroupChatForm::changeInPlace(ChatLogIdx idx, const QString& raw)
{
    auto* const history = qobject_cast<ChatHistory*>(&chatLog);
    return history && history->changeQueued(idx, raw);
}

void GroupChatForm::sendEdit(ChatLogIdx idx, const QString& raw)
{
    const QByteArray id = chatLog.at(idx).getContentAsMessage().message.wireId;
    const quint32 now = static_cast<quint32>(QDateTime::currentSecsSinceEpoch());
    const QByteArray packet = Air::groupEditPacket(id, now, raw);
    if (packet.isEmpty() || !chatLog.editOwnText(idx, raw, now)) {
        return;
    }
    // The newest edit of a text goes: an older one that waits goes no more.
    pendingEdits.insert(id, packet);
    sendPendingEdits();
    // One that waits for the group waits across a restart too (Android GroupMessage.edit_pending).
    if (pendingEdits.contains(id) && airLocal) {
        airLocal->keepPendingGroupEdit(groupKey(), packet);
    }
}

void GroupChatForm::sendPendingEdits()
{
    if (pendingEdits.isEmpty()) {
        return;
    }
    // toxcore takes a packet while it has confirmed nobody else, and says it went; it refuses an
    // observer's.
    const int groupNumber = static_cast<int>(group->getId());
    if (selfRole == Air::GroupRole::Observer
        || !Air::groupTakesText(core.getGroupConnection(groupNumber),
                                core.getGroupNumberPeers(groupNumber))) {
        return;
    }
    for (auto it = pendingEdits.begin(); it != pendingEdits.end();) {
        if (!core.sendGroupCustomPacket(groupNumber, it.value())) {
            qDebug() << "Our edit did not go to group" << group->getId() << "and waits";
            return;
        }
        if (airLocal) {
            airLocal->dropPendingGroupEdit(groupKey(), it.key());
        }
        it = pendingEdits.erase(it);
    }
}

bool GroupChatForm::canReportEntry(ChatLogIdx idx)
{
    return prepareReport(idx);
}

void GroupChatForm::reportEntry(ChatLogIdx idx)
{
    if (prepareReport(idx)) {
        report();
    }
}

Air::DeleteFacts GroupChatForm::deleteFacts(ChatLogIdx idx) const
{
    // A text by the 4-byte id toxcore gave it, a file by its 32-byte id, as 0x42 names them.
    constexpr int textIdBytes = 4;
    constexpr int fileIdBytes = 32;
    Air::DeleteFacts facts = GenericChatForm::deleteFacts(idx);
    Air::MessageEffect::Anchor anchor = Air::MessageEffect::Anchor::Text;
    QByteArray id;
    // KHANDAQ (GRP-19): a group we left deletes for us alone.
    facts.anchored =
        !group->isLeft() && selfRole != Air::GroupRole::Observer && chatLog.privateEntry(idx).isNull()
        && reactionAnchorOf(idx, &anchor, &id)
        && id.size() == (anchor == Air::MessageEffect::Anchor::Text ? textIdBytes : fileIdBytes);
    return facts;
}

void GroupChatForm::deleteEntries(const std::vector<ChatLogIdx>& entries, bool everyone)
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
            const QByteArray packet = Air::groupDeletePacket(anchor, id, now);
            if (!packet.isEmpty()) {
                // It takes the place of an edit of the same text that waits.
                pendingEdits.insert(id, packet);
                ids.append(id);
            }
        }
        sendPendingEdits();
        // One that waits for the group waits across a restart too, as an edit does.
        for (const QByteArray& id : ids) {
            if (pendingEdits.contains(id) && airLocal) {
                airLocal->keepPendingGroupEdit(groupKey(), pendingEdits.value(id));
            }
        }
    }
    GenericChatForm::deleteEntries(entries, everyone);
}

bool GroupChatForm::stopInTransit(ChatLogIdx idx)
{
    const ChatLogItem& item = chatLog.at(idx);
    if (item.getContentType() == ChatLogItem::ContentType::message) {
        auto* const history = qobject_cast<ChatHistory*>(&chatLog);
        if (history && replyAuthorOf(item).self
            && item.getContentAsMessage().state == MessageState::pending) {
            history->takeBackQueued(idx);
        }
        return false;
    }
    if (item.getContentType() != ChatLogItem::ContentType::fileTransfer) {
        return false;
    }
    const ToxFile& file = item.getContentAsFile().file;
    switch (Air::fileStopOnDelete(file.direction == ToxFile::RECEIVING, file.status)) {
    case Air::FileStop::None:
        break;
    case Air::FileStop::CancelSending:
        emit groupFileSendCancelled(group->getPersistentId(), file);
        break;
    case Air::FileStop::Decline:
    case Air::FileStop::CancelReceiving:
        emit groupFileWanted(group->getPersistentId(), file, false);
        break;
    }
    return false;
}

QString GroupChatForm::forwardRefusal(bool withFiles) const
{
    std::ignore = withFiles;
    // KHANDAQ (inbox #122): the words a row of the picker has room for, and the toast says.
    // KHANDAQ (GRP-19): nothing goes to a group we left.
    if (group->isLeft()) {
        return AirStrings::text(AirStrings::Text::GroupLeftBar);
    }
    if (right != Air::ComposeRight::Write) {
        return AirStrings::text(AirStrings::Text::ForwardReadOnly);
    }
    const Air::GroupHint hint = groupHint();
    return hint.sendWaits() ? AirStrings::groupHintText(hint) : QString();
}

void GroupChatForm::showAuthorMenu(ChatLogIdx idx, const QPoint& globalPos)
{
    if (idx < chatLog.getFirstIdx() || idx >= chatLog.getNextIdx()) {
        return;
    }
    const ChatLogItem& item = chatLog.at(idx);
    const ToxPk sender = item.getSender();
    // KHANDAQ (K-01, 29.11.2026, inbox #72): an author nothing proved has no menu either.
    if (sender.isEmpty() || item.getContentType() == ChatLogItem::ContentType::systemMessage
        || item.isAuthorUnconfirmed()) {
        return;
    }
    // KHANDAQ (0.2.63): named as the transcript names them, a relayed author with no name too.
    const QString key = sender.toString();
    showMemberMenu(key,
                   Air::authorUnnamed(item.getDisplayName(), key) ? Air::unnamedAuthorName(key)
                                                                   : item.getDisplayName(),
                   globalPos);
}

void GroupChatForm::showMemberMenu(const QString& memberKey, const QString& absentName,
                                   const QPoint& globalPos)
{
    const ToxPk key(memberKey);
    // KHANDAQ (inbox #74): a key we had in the group before is ours too, not a member gone.
    // KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 7, rule 1): nobody's name in a group we left
    // opens a menu.
    if (key.isEmpty() || group->isLeft() || isSelfKey(key)
        || core.isGroupPreviousSelfKey(static_cast<int>(group->getId()), key)) {
        return;
    }
    Air::GroupMember member;
    const bool present = memberWithKey(key.toString(), absentName, &member);
    dossier->showMemberMenu(member, globalPos, memberInfo(member), present);
}

bool GroupChatForm::memberWithKey(const QString& memberKey, const QString& absentName,
                                  Air::GroupMember* member) const
{
    if (Air::memberWithKey(members, memberKey, member)) {
        return true;
    }
    // Gone from the group, or not listed yet: the key still takes a mute and a hide.
    *member = Air::GroupMember();
    member->publicKey = memberKey;
    member->name = Names::keptName(absentName, memberKey, Names::Role::Member);
    member->listed = false;
    return false;
}

AirGroupInfo GroupChatForm::memberInfo(const Air::GroupMember& member) const
{
    AirGroupInfo info;
    info.groupKey = groupKey();
    info.selfRole = selfRole;
    info.voice = voice;
    info.network = selfNetwork;
    info.members = members;
    // KHANDAQ (task 46, GRP-31, rule 22): wherever their menu or page opens from.
    info.listHidden = listHiddenFromUs();
    if (member.publicKey.isEmpty()) {
        return info;
    }
    if (airLocal && airLocal->isMuted(ToxPk(member.publicKey))) {
        info.mutedMembers.insert(member.publicKey);
    }
    if (settings.getHiddenMembers().contains(member.publicKey)) {
        info.hiddenMembers.insert(member.publicKey);
    }
    const Air::LocalStore::MemberContact contact =
        member.isSelf ? Air::LocalStore::MemberContact() : contactOf(member.publicKey);
    if (!contact.isNull()) {
        info.memberContacts.insert(member.publicKey, contact);
    }
    return info;
}

void GroupChatForm::openMemberPage(const Air::GroupMember& member)
{
    if (memberPageWindow) {
        memberPageWindow->cancel();
    }
    AirDialog* const window =
        AirDialog::notice(this, AirStrings::text(AirText::GroupMemberPageTitle), QString());
    if (!window) {
        return;
    }
    auto* const page = new AirMemberPage();
    window->setContent(page);
    memberPageWindow = window;
    memberPage = page;
    page->setMember(member, true, false, Air::MemberLink::None, {}, false, false);
    connect(page, &AirMemberPage::itemChosen, this, [this](Air::MemberItem item) {
        if (!memberPage) {
            return;
        }
        Air::GroupMember chosen;
        memberWithKey(memberPage->member().publicKey, memberPage->member().name, &chosen);
        const AirGroupInfo info = memberInfo(chosen);
        if (memberPageWindow) {
            memberPageWindow->cancel();
        }
        dossier->runMemberItem(chosen, item, info);
    });
    connect(page, &AirMemberPage::keyCopied, this, [this](const QString& key) {
        QApplication::clipboard()->setText(key);
        AirToast::post(this, AirStrings::text(AirText::DossierKeyCopied));
    });
    refreshMemberPage();
}

void GroupChatForm::refreshMemberPage()
{
    if (!memberPage || !memberPageWindow) {
        return;
    }
    Air::GroupMember member;
    const bool present =
        memberWithKey(memberPage->member().publicKey, memberPage->member().name, &member);
    const AirGroupInfo info = memberInfo(member);
    const Air::MemberFacts facts = AirGroupDossier::memberFacts(member, info, present);
    // KHANDAQ (rule 5): Link while toxcore lists them and this computer reaches them.
    const int peerId = facts.listed && member.online ? peerIdOf(member.publicKey) : -1;
    const Air::MemberLink link =
        peerId >= 0 ? core.getGroupPeerLink(static_cast<int>(group->getId()), peerId)
                    : Air::MemberLink::None;
    memberPage->setMember(member, Air::nodeOnline(selfNetwork), facts.muted, link,
                          Air::memberItems(facts), Air::memberPageShowsKey(facts),
                          keptLinkOf(member.publicKey) && !facts.contact);
    for (AirButton* const control : memberPage->findChildren<AirButton*>()) {
        memberPageWindow->addFocusable(control);
    }
    memberPageWindow->contentChanged();
}

void GroupChatForm::tellNotHere(const Air::GroupMember& member)
{
    AirToast::post(this, AirStrings::text(AirText::GroupMemberNotHere).arg(Names::isolate(member.name)));
}

QString GroupChatForm::mentionBlockFor(const QString& words) const
{
    return Air::mentionBlock(Air::collectMentions(words, members));
}

bool GroupChatForm::repliesElsewhere(ChatLogIdx idx) const
{
    return !chatLog.privateEntry(idx).isNull();
}

void GroupChatForm::replyElsewhere(ChatLogIdx idx)
{
    const Air::PrivateEntry entry = chatLog.privateEntry(idx);
    if (!entry.isNull()) {
        openPrivate(entry.peerKey);
    }
}

void GroupChatForm::refreshMentions()
{
    int start = -1;
    QString query;
    // KHANDAQ (parity 28.11.2026): a mention being typed lies in the paragraph of the caret, and
    // this runs twice a key (the text and the caret change): the paragraph is read, not the field.
    const QTextCursor caret = msgEdit->textCursor();
    const QTextBlock paragraph = caret.block();
    const bool typing = right == Air::ComposeRight::Write && msgEdit->hasFocus()
                        && Air::mentionQueryAt(paragraph.text(), caret.positionInBlock(), &start,
                                               &query);
    if (typing) {
        // Where the field has it, as Escape keeps it (mentionDismissedAt).
        start += paragraph.position();
    }
    if (!typing) {
        mentionDismissedAt = -1;
        mentionList->setChoices({});
        // KHANDAQ (task 46, GRP-31): the authors are read again at the next mention.
        mentionAuthorsRead = false;
        return;
    }
    // Escape closed it over this "@": it stays closed until the caret leaves the word.
    if (start == mentionDismissedAt) {
        mentionList->setChoices({});
        return;
    }
    mentionDismissedAt = -1;
    // KHANDAQ (GRP-11): the list of @mentions leaves the test clients out; one typed by hand stays a mention.
    const QVector<Air::GroupMember> offered = shownMembers();
    QVector<Air::MentionChoice> choices = Air::mentionChoices(offered, query);
    // KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 21): while the list is hidden from
    // us, of those the founder, the moderators and the authors of a message the log keeps, by the
    // handles of the whole list; one typed by hand stays a mention.
    if (listHiddenFromUs()) {
        if (!mentionAuthorsRead) {
            const auto* const history = qobject_cast<const ChatHistory*>(&chatLog);
            mentionAuthors = history ? history->authorKeys() : QSet<QString>();
            mentionAuthorsRead = true;
        }
        QVector<Air::MentionChoice> kept;
        for (const Air::MentionChoice& choice : choices) {
            if (Air::GroupHiddenList::mentionable(
                    true, Air::GroupHiddenList::isManager(choice.member.role),
                    mentionAuthors.contains(choice.member.publicKey.toUpper()))) {
                kept.append(choice);
            }
        }
        choices = kept;
    }
    mentionList->setChoices(choices, memberPhotos(offered));
    if (mentionList->isVisible()) {
        placeMentions();
        mentionList->raise();
    }
}

void GroupChatForm::insertMention(const Air::MentionChoice& choice)
{
    int start = -1;
    QString query;
    const QString text = msgEdit->toPlainText();
    if (choice.handle.isEmpty()
        || !Air::mentionQueryAt(text, msgEdit->textCursor().position(), &start, &query)) {
        return;
    }
    QTextCursor cursor = msgEdit->textCursor();
    cursor.setPosition(start);
    cursor.setPosition(Air::mentionTokenEnd(text, start), QTextCursor::KeepAnchor);
    cursor.insertText(QStringLiteral("@") + choice.handle + QLatin1Char(' '));
    msgEdit->setTextCursor(cursor);
    mentionList->setChoices({});
    msgEdit->setFocus();
}

void GroupChatForm::placeMentions()
{
    const QPoint composerTop = composer->mapTo(this, QPoint(0, 0));
    const int width = std::min(composer->width() - 2 * AirTokens::Space::s16,
                               AirTokens::Size::listColumn);
    const int height = mentionList->sizeHint().height();
    const QRect logical(composerTop.x() + AirTokens::Space::s16,
                        composerTop.y() - height - AirTokens::Space::s4, std::max(0, width), height);
    mentionList->setGeometry(QStyle::visualRect(layoutDirection(), rect(), logical));
}

bool GroupChatForm::prepareReport(ChatLogIdx idx)
{
    const ChatLogItem& item = chatLog.at(idx);
    const ToxPk& sender = item.getSender();
    if (isSelfKey(sender)) {
        return false;
    }
    // KHANDAQ (0.2.57, review): the mail names the author only when toxcore vouches for them. An
    // entry without a key, or a file a member relayed, in this launch (ToxFile::relayed) or an
    // earlier one (AirLocal::isRelayed), is still reported, by nobody's name (Air::reportMailUrl).
    // 0.2.63: so is a relayed text, by the mark ChatHistory::onMessageSynced keeps.
    bool vouched = !sender.isEmpty();
    // KHANDAQ (0.2.63): the store is read once, as a plain pointer. A QPointer is read again on
    // each use, and GCC does not carry the check over to the second read; isRelayed is virtual
    // since #174, so the call loads through that read and the Windows build stopped here
    // (-Werror=null-dereference). Nothing below can delete the store: it lives as long as Widget.
    const AirLocal* const marks = airLocal.data();
    QString text;
    switch (item.getContentType()) {
    case ChatLogItem::ContentType::message:
        text = item.getContentAsMessage().message.content;
        // KHANDAQ (0.2.63): nor a text a member relayed from the history (ChatHistory marks it).
        if (marks
            && marks->isRelayed(Air::textEntryKey(groupKey(), sender.toString(),
                                                  item.getTimestamp().toMSecsSinceEpoch()))) {
            vouched = false;
        }
        break;
    case ChatLogItem::ContentType::fileTransfer: {
        // A file says what it is by its name; what is in it stays on this computer.
        const ToxFile& file = item.getContentAsFile().file;
        text = file.fileName;
        const bool relayed =
            file.relayed
            || (marks && !file.resumeFileId.isEmpty()
                && marks->isRelayed(Air::fileEntryKey(groupKey(), file.resumeFileId)));
        vouched = vouched && !relayed;
        break;
    }
    case ChatLogItem::ContentType::systemMessage:
        return false;
    }
    menuReport = Air::GroupReport{group->getName(), vouched ? sender.toString() : QString(),
                                  item.getTimestamp(), text};
    return true;
}

void GroupChatForm::report()
{
    const QUrl mail = Air::reportMailUrl(menuReport);
    // Who and where, never the words of the message.
    qDebug() << "Report: a mail to" << mail.path() << "about a message of"
             << menuReport.authorKey.left(8) << "in a group," << mail.toEncoded().size() << "bytes";
    if (!QDesktopServices::openUrl(mail)) {
        qWarning() << "Report: no mail app took the mail";
        // KHANDAQ (0.2.57, review): as iOS does, the person sees where to write instead: the title
        // of Report and support's address, no new words to translate.
        AirDialog::notice(this, AirStrings::text(AirText::MessageReport),
                          QString::fromLatin1(Air::reportAddress));
    }
}

void GroupChatForm::joinGroupCall()
{
    // KHANDAQ (task 29, docs/PLAY-NEXT.md section 0): a call in a group ends a voice note that
    // plays, as a call with a person does, and with it its chain.
    AirVoicePlayer::instance().stop();
    CoreAV* av = core.getAv();
    av->joinGroupCall(*group);
    audioInputFlag = true;
    audioOutputFlag = true;
    inCall = true;
}

void GroupChatForm::leaveGroupCall()
{
    // Nothing is held in a call that is over.
    pushToTalk.stop();
    CoreAV* av = core.getAv();
    av->leaveGroupCall(group->getId());
    audioInputFlag = false;
    audioOutputFlag = false;
    inCall = false;
}
