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

#include "genericchatform.h"
#include "src/core/groupid.h"
#include "src/core/toxpk.h"
#include "src/model/air/aircommunity.h"
#include "src/model/air/airgroup.h"
#include "src/model/air/airgroupcontact.h"
#include "src/model/air/airinvitemembers.h"
#include "src/model/air/airlocalstore.h"
#include "src/model/air/airmention.h"
#include "src/persistence/igroupsettings.h"
#include "src/widget/air/airpushtotalk.h"

#include <QElapsedTimer>
#include <QHash>
#include <QMap>
#include <QPointer>
#include <QSet>
#include <QTimer>

#include <functional>

namespace Ui {
class MainWindow;
}
class AirCommunityCard;
class AirDialog;
class AirGroupDossier;
namespace Air {
namespace AutoDelete {
class People;
}
} // namespace Air
class AirMemberPage;
class AirLocal;
class AirMentionList;
class AirSource;
class AirPrivateThread;
class Group;
class TabCompleter;
class IMessageDispatcher;
struct AirGroupInfo;
struct Message;
class Settings;
class DocumentCache;
class SmileyPack;
class Style;
class IMessageBoxManager;
class FriendList;
class GroupList;

/**
 * The conversation of a group (E13 to E15). Its head says how many are in the group and how many
 * are online ("128 members, 37 online"); the line under the field says only why a message cannot go
 * now (task 19A), and the field counts down the last tenth of a group message. Who
 * may not write gets a read-only bar with a way to write to a moderator. The title unfolds the
 * group dossier: the roles in words, the members and what the founder and the moderators may do to
 * them, the key, Invite and Leave.
 */
class GroupChatForm : public GenericChatForm
{
    Q_OBJECT
public:
    GroupChatForm(Core& core_, Group* chatGroup, IChatLog& chatLog_,
        IMessageDispatcher& messageDispatcher_, Settings& settings_,
        DocumentCache& documentCache, SmileyPack& smileyPack, Style& style,
            IMessageBoxManager& messageBoxManager, FriendList& friendList,
            GroupList& groupList);
    ~GroupChatForm();

    /**
     * The marks kept on this device (the mutes and the private messages with members) and the
     * state of our own node, which the line under the field names while the group is not connected.
     */
    void setAir(AirLocal* local, AirSource* source);
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md sections 5.2 and 9): our own timer here (Auto-delete my
     * messages) and the line under the menu of a message with an end; null in Khandaq Community.
     */
    void setAutoDelete(Air::AutoDelete::People* people);
    /** Unfolds the private messages with the member who has this key in the group. */
    void openPrivate(const QString& peerKey);
    /** KHANDAQ (parity CNT-12): Info of the row: the dossier unfolds, if it is not open. */
    void showDossier();
    /** Whether the private messages with this member are unfolded now. */
    bool isPrivateOpen(const QString& peerKey) const;
    /**
     * KHANDAQ (names, 30.11.2026, NAMES.md §3.5): Fix of the name band for our name in this group:
     * the dossier opens on it (AirGroupDossier::offerSelfNameFix).
     */
    void offerSelfNameFix();
    /**
     * KHANDAQ (inbox #13, 27.11): whether our role may rename the group now, as toxcore has it
     * (Air::canRenameGroup): the list's menu offers Rename then, as the dossier does.
     */
    bool offersRename() const;
    /**
     * KHANDAQ (0.2.60): invites the chosen contacts to the group; the invitation of a contact
     * offline now is kept in local, which sends it once they are online (Widget::sendOutgoingInvites).
     */
    static Air::InviteTally sendInvites(Core& core, AirLocal* local, uint32_t groupNumber,
                                        const GroupId& groupId,
                                        const QVector<Air::InviteCandidate>& chosen);
    /** Says how the invitations went: a toast, or a notice over dialogOn when any was refused. */
    static void tellInvites(QWidget* toastOn, QWidget* dialogOn, const Air::InviteTally& tally);
    /**
     * KHANDAQ (29.11.2026, inbox #70): whether the contact is in the group already, as the invite
     * list marks them (DESIGN-group-invite-members.md §3); nothing invites them to it then.
     */
    bool isInGroup(const ToxPk& contactKey) const;
    /** The toast that a contact is in the group already, by the name the list shows them by. */
    static void tellAlreadyMember(QWidget* toastOn, const QString& name);
    /**
     * KHANDAQ (task 14, desktop part 2, docs/LARGE-FILES.md section 3): a send of these files that
     * takes more than 15 minutes at the pace of this computer (Core::groupSendPace; task 24, D2)
     * asks first, once, with that time: Send runs toGroup, Send in a personal chat asks the window
     * for a person (personalSendAsked), and Cancel sends nothing. False for a send that does not
     * ask, which the caller sends itself. groupCap: the largest file the group takes, which neither
     * asks nor counts above it (Air::LargeFiles::groupSendCapBytes).
     */
    bool askLongSend(const QStringList& paths, const QString& caption, bool asAlbum,
                     qint64 groupCap, std::function<void()> toGroup);
#ifdef KHANDAQ_SCREENSHOT_HOOK
    /** Test builds only: asks about an action on the member with this name, as their menu does. */
    void askMemberActionForShots(const QString& name, Air::MemberAction action);
    /** Test builds only: the menu of the member with this key, as a click on their name opens it. */
    void memberMenuForShots(const QString& memberKey);
    /**
     * Test builds only: KHANDAQ (GRP-02) the item of the member's menu with this word of the vectors
     * (details, botInfo, write, ...), as their menu runs it, offered or not; the member by their key,
     * or by the name their row shows.
     */
    void memberItemForShots(const QString& memberKey, const QString& item);
    /** Test builds only: Hide their messages or Show their messages, as their menu does it. */
    void hideMemberForShots(const QString& memberKey, bool hidden);
#endif
    /**
     * KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md): the state of the group's member list
     * changed (GroupHiddenListService::changed): the list, its search, the @mentions, the menus and
     * the switch follow it.
     */
    void hiddenListChanged();
    /**
     * KHANDAQ (task 46, GRP-31, rule 26): the service line that member (none: we) hid the list
     * (hidden) or made it visible, written with the other service lines of the group (SET-04).
     */
    void addMemberListLine(const ToxPk& member, bool hidden);
    /**
     * KHANDAQ (task 46, GRP-31, rule 22): whether the list hides this member, by their key in the
     * group, from us: it is hidden from us (rule 17) and they are neither the founder nor a
     * moderator by the role the roster knows them by (toxcore's, else the one kept); a key the
     * roster does not know is neither. Nothing then offers to ask them to be a contact. A key not
     * of 64 hexadecimal digits hides nobody (Air::GroupHiddenList::isMemberKey).
     */
    bool hidesMember(const QString& memberKey) const;

signals:
    /**
     * KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md): we added a reaction to a member's message: the member's key in the
     * group, the anchor as the packet carries it (32 bytes), the emoji, the kind of the message and, for a text, its
     * words. The window may wake the contact who is that member, once.
     */
    void groupReactionAdded(const QByteArray& author, const QByteArray& anchor, const QString& emoji,
                            const QString& reactedKind, const QString& reactedText);
    /**
     * Leaving was confirmed in the dossier: the main window leaves the group. KHANDAQ (GRP-19):
     * keepHistory, it stays in the list as one we left (docs/GROUP-SETTINGS.md section 8).
     */
    void leaveRequested(const GroupId& groupId, bool keepHistory);
    /** KHANDAQ (GRP-19, section 8, rule 5): Delete in the dossier of a group we left. */
    void deleteRequested(const GroupId& groupId);
    /** KHANDAQ (parity GRP-06): clearing the history of the group on this device was confirmed. */
    void clearHistoryRequested(const GroupId& groupId);
    /** KHANDAQ (parity GRP-05): "Enter password" in the dossier of a group that refused ours. */
    void passwordAsked(const GroupId& groupId);
    /** KHANDAQ (inbox #137, 04.12.2026): the founder chose the history for new members. */
    void newMemberHistoryChosen(const QByteArray& groupChatId, bool visible);
    /**
     * KHANDAQ (task 46, GRP-31, rule 25): the founder or a moderator turned Hide the member list on
     * (hidden) or off in the dossier.
     */
    void hiddenListChosen(const QByteArray& groupChatId, bool hidden);
    /** KHANDAQ (0.2.57): Accept on a file of the group held for a tap: the main window writes it. */
    void heldFileAccepted(const GroupId& groupId, const ToxFile& file);
    /** KHANDAQ (inbox #106): Cancel on a file of ours that goes into the group: the window stops it. */
    void groupFileSendCancelled(const GroupId& groupId, const ToxFile& file);
    /**
     * KHANDAQ (task 14): Send again on a file of ours that failed in the group: the window queues
     * it again.
     */
    void groupFileSentAgain(const GroupId& groupId, const ToxFile& file);
    /**
     * KHANDAQ (inbox #106, task 14): Accept or Download again (wanted), or Decline or Cancel, on a
     * file of a member: the window fetches or stops it.
     */
    void groupFileWanted(const GroupId& groupId, const ToxFile& file, bool wanted);
    /**
     * KHANDAQ (26.11.2026): "Add to contacts" on a member who is not a contact: the main window
     * offers them our ID over the group.
     */
    void contactOfferRequested(const GroupId& groupId, const ToxPk& member);
    /** KHANDAQ (26.11.2026): "Open the conversation" with the contact a member is. */
    void contactConversationRequested(const ToxPk& contactKey);
    /**
     * KHANDAQ (26.11.2026): a private message went to the member with peerKey in the group: it
     * stands in the feed of the group too, for us alone.
     */
    void privateMessageSent(const GroupId& groupId, const QString& peerKey, const QString& peerName,
                            const QString& text);
    /**
     * KHANDAQ (task 14, desktop part 2, section 3): Send in a personal chat, on the question before
     * a long send: the same files, and the caption of the send, go to the person the window asks
     * for instead.
     */
    void personalSendAsked(const QStringList& paths, const QString& caption, bool asAlbum);

private slots:
    void onScreenshotClicked() override;
    void onAttachClicked() override;
    /**
     * KHANDAQ (0.2.60): files pasted into the field go to the group (they were dropped), once
     * Send is pressed over their list (beta ideas 2026-11-20).
     */
    void onPasteFiles(const QStringList& paths) override;
    void onMicMuteToggle();
    void onVolMuteToggle();
    void onCallClicked();
    void onUserJoined(const ToxPk& user, const QString& name);
    void onUserLeft(const ToxPk& user, const QString& name);
    void onPeerNameChanged(const ToxPk& peer, const QString& oldName, const QString& newName);
    /** KHANDAQ (30.11.2026, owner task 9): authorKey is who renamed it, empty when not known. */
    void onTitleChanged(const QString& author, const QString& title, const ToxPk& authorKey);

protected:
    qint64 menuExpires(ChatLogIdx idx) const override;
    void sendPreparedFiles(const QStringList& paths) override;
    void sendPreparedAlbum(const QStringList& paths, const QString& caption, bool asAlbum) override;
    void sendForwardedWithLine(const QStringList& paths, const QString& line,
                               bool asAlbum) override;
    /**
     * KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 4): a circle goes as a v1 group file whose
     * id is its tag, through the queue of the group's files as an item of an album goes.
     */
    void sendCircle(const QString& path, const QByteArray& tag) override;
    bool offersCircles() const override;
    void keyPressEvent(QKeyEvent* ev) final;
    void keyReleaseEvent(QKeyEvent* ev) final;
    // drag & drop
    void dragEnterEvent(QDragEnterEvent* ev) final;
    void dropEvent(QDropEvent* ev) final;
    void showEvent(QShowEvent* event) override;
    void hideEvent(QHideEvent* event) override;
    /**
     * Who gets a message sent now, for the line under the field and whether Send waits
     * (Air::GroupHint::make of the group's reach and our own node). KHANDAQ (MED-19, 14.12.2026):
     * a test's form may give another.
     */
    virtual Air::GroupHint groupHint() const;
    bool canSendNow() const override;
    /**
     * KHANDAQ (MED-19, 13.12.2026): a circle goes whenever we may write in the group, also while
     * nobody in it would get it yet: it waits in the group's queue, as a file does, keeps its row
     * across a start (Widget::resumeWaitingGroupFiles) and goes with its tag once someone can get
     * it. It waited in its preview with Send, in memory only, and a quit lost it. Since 14.12.2026
     * a voice note too, which waited with Send while the microphone kept recording.
     */
    bool canSendRecordingNow() const override;
    /**
     * Send of a recording goes while it does not for a text (canSendRecordingNow), and the line
     * under the field says what waits (refreshComposeHint).
     */
    void toSendShownChanged() override;
    /** Report shows on a message or a file someone else sent (SPEC-community, item 5). */
    void prepareChatMenu(QPoint globalPos) override;
    /**
     * KHANDAQ (0.2.58): a member by their name in the group and their key in it; us by ours, as
     * the members know us.
     */
    ReplyAuthor replyAuthorOf(const ChatLogItem& item) const override;
    /**
     * KHANDAQ (0.2.63): a message or a file with its id and a known author, while we are more
     * than an observer: toxcore carries no custom packet of an observer.
     */
    bool canReactTo(ChatLogIdx idx) const override;
    /**
     * KHANDAQ (0.2.63): the entry shows it, and it goes to the group once (packet 0x43), naming
     * whose the entry is (replyAuthorOf): one that does not go is not sent again, as on Android.
     */
    void reactTo(ChatLogIdx idx, const QString& emoji) override;
    /**
     * KHANDAQ (28.11.2026): a text of ours with the id toxcore gave it, as the edit 0x41 points at
     * it, while we may write.
     */
    bool canEdit(ChatLogIdx idx) const override;
    /**
     * KHANDAQ (parity MSG-03, X-9 3.1): a text of ours that waits for the group changes in
     * place; once it has its id, the packet 0x41 within 48 hours.
     */
    Air::EditWay editWayOf(ChatLogIdx idx) const override;
    bool changeInPlace(ChatLogIdx idx, const QString& raw) override;
    /**
     * KHANDAQ (28.11.2026): the entry shows the text at once, and 0x41 carries it to the group.
     * KHANDAQ (28.11.2026, review): while nobody in the group would get it, it waits, the newest
     * edit of each text, across a restart too (Air::LocalStore::pendingGroupEdits), and goes once
     * someone would (sendPendingEdits).
     */
    void sendEdit(ChatLogIdx idx, const QString& raw) override;
    /** KHANDAQ (26.11.2026): the members the words mention by @handle, before the words. */
    QString mentionBlockFor(const QString& words) const override;
    /**
     * KHANDAQ (26.11.2026): a private message in the feed is answered in private, never quoted
     * into the group.
     */
    bool repliesElsewhere(ChatLogIdx idx) const override;
    void replyElsewhere(ChatLogIdx idx) override;
    /**
     * KHANDAQ (wave 1, 30.11.2026): the menu of a message in a group (spec-wave1 B, item 11):
     * Report on someone else's (prepareReport); Delete for Everyone on a text or a file of ours
     * with its id, while we are more than an observer, as packet 0x42 (Air::groupDeletePacket) to
     * every member, waiting as an edit does while nobody would get it (sendPendingEdits). A private
     * message of the feed is deleted here only. Forward says why the group takes no message now.
     */
    bool canReportEntry(ChatLogIdx idx) override;
    void reportEntry(ChatLogIdx idx) override;
    Air::DeleteFacts deleteFacts(ChatLogIdx idx) const override;
    void deleteEntries(const std::vector<ChatLogIdx>& entries, bool everyone) override;
    /**
     * KHANDAQ (parity MSG-29): a text of ours that waits for the group goes no more, a file of
     * ours on its way stops as its Cancel stops it, one of a member not here as its Decline; the
     * entry is deleted then as any other.
     */
    bool stopInTransit(ChatLogIdx idx) override;
    QString forwardRefusal(bool withFiles) const override;
    /** KHANDAQ (inbox #113): a forward of a message of the group, with its title for Saved Messages. */
    Air::ForwardWhere forwardsFrom() const override;
    QString forwardGroupTitle() const override;

private:
    void retranslateUi();
    /** KHANDAQ (task 31): the choices of Auto-delete my messages (section 9, rule 2). */
    void chooseAutoDelete(const QPoint& globalPos);
    QPointer<Air::AutoDelete::People> autoDelete;
    /** Whether the entry is someone else's message or file; if so it is the one Report mails. */
    bool prepareReport(ChatLogIdx idx);
    /** Whether the key is ours: the key of our profile, or the one this group knows us by. */
    bool isSelfKey(const ToxPk& key) const;
    /**
     * KHANDAQ (0.2.58): a click on the name over someone else's entry opens the menu their row in
     * the dossier opens, under the name; for someone no longer in the group, what their key allows.
     */
    void showAuthorMenu(ChatLogIdx idx, const QPoint& globalPos);
    /**
     * The menu of the member with this key at globalPos; absentName names them when they are not
     * in the group now.
     */
    void showMemberMenu(const QString& memberKey, const QString& absentName,
                        const QPoint& globalPos);
    /**
     * KHANDAQ (GRP-02): the member with this key as their menu and their own page read them: from the
     * roster while it has them (returns true), else by their key alone, named absentName.
     */
    bool memberWithKey(const QString& memberKey, const QString& absentName,
                       Air::GroupMember* member) const;
    /**
     * KHANDAQ (GRP-02): what the menu of this one member needs of the group (AirGroupDossier::memberFacts):
     * our role and our node, and the marks this device keeps of them: muted, hidden, the contact they are.
     */
    AirGroupInfo memberInfo(const Air::GroupMember& member) const;
    /**
     * KHANDAQ (GRP-02, docs/GROUP-SETTINGS.md section 7, rule 5): Key and link: the member's own page,
     * in a window over the chat (AirMemberPage), which follows them while it is open
     * (refreshMemberPage); an item chosen there closes it and acts as from their menu.
     */
    void openMemberPage(const Air::GroupMember& member);
    void refreshMemberPage();
    /**
     * KHANDAQ (GRP-02, rule 4): an item found the member gone from the group as it ran: nothing was
     * done, and a toast says "%1 is not in the group now".
     */
    void tellNotHere(const Air::GroupMember& member);
    /**
     * KHANDAQ (26.11.2026): the contact a member is: kept so on this device and a contact still;
     * a null one otherwise.
     */
    /** KHANDAQ (GRP-11): the members but the test clients: the dossier's list, its numbers, @mentions. */
    QVector<Air::GroupMember> shownMembers() const;
    /**
     * KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 17): whether the list is hidden from
     * us now: the state this device holds says hidden, and our role, read from toxcore at each look,
     * is neither founder nor moderator (a group we left counts as neither); never in Khandaq
     * Community.
     */
    bool listHiddenFromUs() const;
    /** KHANDAQ (task 46, GRP-31, rule 25): in the group, and its founder or a moderator now. */
    bool managesListNow() const;
    /**
     * KHANDAQ (task 46, GRP-31, rule 23): whether the lines of this member's join, exit and new
     * name are written: not while the list is hidden from us, but of a key of ours.
     */
    bool writesLinesOf(const ToxPk& member) const;
    Air::LocalStore::MemberContact contactOf(const QString& memberKey) const;
    /**
     * KHANDAQ (inbox #161): whether the member's link to a contact, kept before the proof, waits
     * for that contact (docs/DESIGN-group-member-proof.md section 8).
     */
    bool keptLinkOf(const QString& memberKey) const;
    /**
     * KHANDAQ (GRP-10, docs/GROUP-SETTINGS.md section 4, rule 9.4): while the join after Enter
     * password waits for an invitation, the line that asks for one; empty otherwise.
     */
    QString joinWaitsText() const;
    /**
     * KHANDAQ (inbox #81): the photos of the contacts behind these members, by the member's key,
     * for their tiles; a member without one, or whose contact went, keeps the initials. The name
     * stays the one they have in the group.
     */
    QHash<QString, QPixmap> memberPhotos(const QVector<Air::GroupMember>& shown) const;
    /** KHANDAQ (26.11.2026): the list over the field follows the mention typed at the caret. */
    void refreshMentions();
    /** Puts "@handle " in place of the mention being typed. */
    void insertMention(const Air::MentionChoice& choice);
    /** The list stands over the composer, at its start edge. */
    void placeMentions();
    /** Opens the mail to support about menuReport in the person's mail app. */
    void report();
    /** Asks toxcore again who is in the group and what you may do, and shows it everywhere. */
    void refreshMembers();
    /**
     * KHANDAQ (task 19A, PWR-02, 05.12.2026): what changed the members has refreshMembers while the
     * conversation shows. Hidden, it asks toxcore nothing for the members: they are kept on this
     * device from the group's list as it stands (keepListedMembers), and showEvent reads them
     * whole. Every group's conversation, shown or not, read every member again at each join and
     * exit (about 5 questions a member).
     */
    void refreshMembersIfShown();
    /**
     * The members the group lists now (Group::getPeerList) kept on this device as refreshMembers
     * keeps them (AirLocal::rememberMembers), each with the role kept for it, a new one a member's,
     * until the conversation shows and toxcore is asked. Only our own keys are asked of toxcore.
     */
    void keepListedMembers();
    /**
     * KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rule 2): a group we left and kept the history
     * of, as refreshMembers shows a group we are in: the members this device saw last, none online;
     * "You left this group." in place of the field and under its name; no call; nothing to send.
     */
    void refreshLeft();
    /**
     * KHANDAQ (task 32, docs/COMMUNITY-HINT.md section 1): the card of Khandaq Community at the top
     * of the chat while the profile is in the group and never pressed Got it (Air::Community::hintOf).
     */
    void showCommunityHint();
    /**
     * KHANDAQ (task 19A, 03.12.2026): the tick: refreshMembers once Core::getGroupPresenceStamp
     * changed, or fullRefreshTicks went by.
     */
    void refreshMembersIfChanged();
    /**
     * KHANDAQ (28.11.2026, review): our edits that wait go, in turn, while the group takes them:
     * someone besides us would get them (Air::groupTakesText), and we are more than an observer.
     */
    void sendPendingEdits();
    /**
     * The line under the field while we may write: why a message cannot go now (groupHintText);
     * KHANDAQ (MED-19, 14.12.2026): while what shows goes into the queue, that it waits.
     */
    void refreshComposeHint();
    void refreshCounter();
    void toggleDossier();
    AirGroupInfo dossierInfo() const;
    QVector<Air::InviteCandidate> inviteCandidates() const;
    /** KHANDAQ (29.11.2026, inbox #70): who is on the roster now, and the contacts among them. */
    Air::RosterMembers rosterMembers() const;
    QString groupKey() const;
    /** The peer number the member with this key has now; -1 once they are gone. */
    int peerIdOf(const QString& peerKey) const;
    void applyMemberAction(const Air::GroupMember& member, Air::MemberAction action);
    void undoRole(const Air::GroupMember& member, Air::GroupRole role);
    /** The founder's switch: toxcore sets who can join, or the reason shows. */
    void setPrivacy(Air::GroupPrivacy privacy);
    /**
     * KHANDAQ (parity GRP-05): a setting of the founder's went, or did not: the dossier asks
     * toxcore again, and said, when it is not empty, says that it did.
     */
    void tellSetting(bool done, const QString& said = QString());
    /**
     * KHANDAQ (beta feedback 2026-11-22): our name in this group only, from the dossier: toxcore
     * takes it and the profile keeps it (Core::setGroupSelfName), or the reason shows.
     */
    void setNameInGroup(const QString& name);
    void inviteContacts(const QVector<Air::InviteCandidate>& chosen);
    void askToWrite();
    void showPrivate(const QString& name, const QString& peerKey);
    /**
     * KHANDAQ (GRP-09): Hide their messages or Show their messages of the member menu, with its
     * toast.
     */
    void setMemberHidden(const Air::GroupMember& member, bool hidden);
    /** KHANDAQ (GRP-09): the private messages with the member as the thread shows them. */
    QVector<Air::LocalStore::PrivateLine> privateLinesShown(const QString& peerKey) const;
    /** Whether the private messages may be answered: not while you are an observer. */
    void refreshPrivateRight();
    void sendPrivate(const QString& peerKey, const QString& text);
    /**
     * KHANDAQ (UX-1, 03.12.2026, #110): tells privateReturn our own node and the members toxcore
     * confirms, and sends what waits once they settled, or waits as long as is left.
     */
    void followPrivateReturn(int confirmed);
    /**
     * KHANDAQ (UX-1, 03.12.2026, #110): our private messages that wait go, in the order written, to
     * each member toxcore lists now; those to a member it does not wait on, behind the first one.
     */
    void sendWaitingPrivate();
    void joinGroupCall();
    void leaveGroupCall();
    /** KHANDAQ (UX-1): what Ctrl+P held makes of the mic, while we are in the call. */
    void setPushToTalk(AirPushToTalk::Mic mic);
    /** KHANDAQ (30.11.2026): whether any of the files went, or waits in the queue to. */
    bool sendFilesToGroup(const QStringList& paths);
    /**
     * KHANDAQ (27.12.2026, GRP-24): when a file of ours goes now, which its packets say and its
     * entry stands at: the next stamp of the chat, after the texts before it (nextEntryTime).
     */
    qint64 sentNowMs();
    /**
     * An album, or files and the words after them, into the group (sendPreparedAlbum).
     * forwardLine: KHANDAQ (inbox #171), caption is the line of a forward (sendForwardedWithLine).
     */
    void sendAlbumToGroup(const QStringList& paths, const QString& caption, bool asAlbum,
                          bool forwardLine = false);
    /**
     * KHANDAQ (beta ideas 2026-11-20): files chosen, pasted or dropped are listed in a dialog and
     * go on Send (offerFiles); who may not write is not asked, as no file of theirs goes.
     */
    void askToSendFiles(const QStringList& paths);
    QByteArray compressImageForGroup(const QString& path, QString* sendName) const;

private:
    Core& core;
    Group* group;
    TabCompleter* tabber;
    bool inCall;
    /** KHANDAQ (UX-1): Ctrl+P held, in a voice call of an old group. */
    AirPushToTalk pushToTalk;
    Settings& settings;
    Style& style;
    FriendList& friendList;
    QPointer<AirLocal> airLocal;
    AirCommunityCard* communityCard = nullptr;
    QPointer<AirSource> airSource;
    AirGroupDossier* dossier = nullptr;
    AirPrivateThread* privateThread = nullptr;
    /** KHANDAQ (GRP-02, rule 5): the member's own page while it is open, and its window. */
    QPointer<AirDialog> memberPageWindow;
    QPointer<AirMemberPage> memberPage;
    /** The roster toxcore gave last, by role, online first. */
    QVector<Air::GroupMember> members;
    /**
     * KHANDAQ (GRP-11, docs/MEMBERS.md v2): the keys of the test clients among members, upper case:
     * authors, replies and a mention typed by hand find them in members; the list of the dossier,
     * its numbers and the list of @mentions leave them out (shownMembers).
     */
    QSet<QString> testClients;
    /** KHANDAQ (inbox #81): the contacts behind the members, looked up once each (memberPhotos). */
    mutable Air::MemberContactCache memberContactCache;
    /**
     * KHANDAQ (task 46, GRP-31, rule 21): the keys of the authors the log keeps, upper case, which
     * a list of @mentions hidden from us offers: read once a mention starts, kept while it is typed.
     */
    QSet<QString> mentionAuthors;
    bool mentionAuthorsRead = false;
    Air::GroupReach reach;
    /** The state of our own node when the roster was read last. */
    Air::NetworkState selfNetwork = Air::NetworkState::Direct;
    /**
     * KHANDAQ (UX-1, 03.12.2026, #110): our own node and the members who came back after it, for
     * our private messages that wait (sendWaitingPrivate); its steady clock, and the timer that
     * runs out when they may have settled.
     */
    Air::NodeReturn privateReturn;
    QElapsedTimer privateClock;
    QTimer privateSettle;
    Air::GroupRole selfRole = Air::GroupRole::Member;
    Air::GroupVoice voice = Air::GroupVoice::All;
    Air::ComposeRight right = Air::ComposeRight::Write;
    /** Changes that come together are shown once. */
    QTimer refreshLater;
    /** Presence and the connection to the group have no signal: asked again while it shows. */
    QTimer refreshTicker;
    /** Core::getGroupPresenceStamp when refreshMembers read the members last. */
    quint64 shownStamp = 0;
    /** The ticks since then. */
    int quietTicks = 0;
    /**
     * KHANDAQ (28.11.2026, review): our edits no member got, the packet of each by the id toxcore
     * gave its text; AirLocal keeps them across a restart.
     */
    QMap<QByteArray, QByteArray> pendingEdits;
    /**
     * KHANDAQ (01.12.2026): the time our newest reaction on each message went with, by the id of
     * the text or the file, so that the next one on it goes after it (Air::nextReactionTime).
     */
    QHash<QByteArray, quint32> reactionsSentAt;
    /** They go a while after someone came to be reachable (GroupMessageDispatcher::joinGraceMs). */
    QTimer editsLater;
    QAction* reportAction = nullptr;
    /** The entry the menu was opened on, as Report mails it. */
    Air::GroupReport menuReport;
    AirMentionList* mentionList = nullptr;
    /** Where the "@" of the mention Escape closed the list over stands; -1 for none. */
    int mentionDismissedAt = -1;
};
