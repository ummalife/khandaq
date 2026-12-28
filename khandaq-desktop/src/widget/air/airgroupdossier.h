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

#pragma once

#include "src/model/air/airgroup.h"
#include "src/model/air/airlocalstore.h"
#include "src/widget/air/airgroupsetup.h"
#include "src/widget/air/airpanels.h"

#include <QHash>
#include <QPixmap>
#include <QSet>
#include <QTimer>
#include <QVector>

class AirAttachmentsPanel;
class AirButton;
class AirInviteList;
class AirNameCheck;
class AirMemberRow;
class AirSwitch;
class AirTextField;
class AirTile;
class QBoxLayout;
class QLabel;
class QVBoxLayout;

/** Everything the group dossier says about one group. */
struct AirGroupInfo
{
    QString name;
    /**
     * The group's key, its chat id: 64 hexadecimal characters in upper case. The dossier shows,
     * copies and shares it only while the group is open to anyone with it.
     */
    QString groupKey;
    int tone = 0;
    /**
     * KHANDAQ (beta feedback 2026-11-22): our name in this group, as its members see it; the
     * profile name stays as it is.
     */
    QString selfName;
    Air::GroupReach reach;
    Air::GroupRole selfRole = Air::GroupRole::Member;
    Air::GroupVoice voice = Air::GroupVoice::All;
    Air::GroupPrivacy privacy = Air::GroupPrivacy::InviteOnly;
    /**
     * KHANDAQ (GRP-10, docs/GROUP-SETTINGS.md section 6, rule 6): whether this device has the
     * group's shared state. Before it synced toxcore holds a default, not the group's privacy:
     * the key is not shown or shared then, and Who can join says that it waits for the group.
     */
    bool privacyKnown = true;
    /**
     * KHANDAQ (inbox #13, 27.11): the topic lock, on as toxcore makes a group: with selfRole, it
     * says whether you may rename the group (Air::canRenameGroup).
     */
    bool topicLocked = true;
    /** KHANDAQ (parity GRP-05): what the founder changes; the role and voice come from here. */
    AirGroupSetupInfo setup;
    /**
     * KHANDAQ (GRP-30, docs/LINKS.md section 5): the name the group's link carries, as the phones
     * name a group (Air::groupLinkName, which GroupChatForm asks); empty for a link with no name.
     */
    QString linkName;
    /**
     * KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rule 2): a group we left and kept the history
     * of: the dossier shows its name, its key (privacy says whether it shared it) and the members this
     * device saw last, whose rows open nothing, with Delete in place of Leave the group.
     */
    bool left = false;
    /** KHANDAQ (parity GRP-06): how many system messages the conversation has here. */
    int systemMessages = 0;
    /**
     * KHANDAQ (UX-1, 03.12.2026): the state of our own node. While it is not online
     * (Air::nodeOnline) nothing of the members' presence is known: the head says the state of our
     * node, as the header of the conversation does, the members their roles alone, and nobody
     * gets a message now (head-and-field, "Our own node is off or connecting").
     */
    Air::NetworkState network = Air::NetworkState::Direct;
    /** Everyone in the group, you included, in the order of the roster. */
    QVector<Air::GroupMember> members;
    /**
     * KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 17): the founder or a moderator hid
     * the list from us: it shows the founder, the moderators and you, "The other members are
     * hidden" under them, and Add to contacts for the founder and the moderators alone (rules 18,
     * 20 and 22). The numbers stay those of members, every one of them (rule 19).
     */
    bool listHidden = false;
    /** The keys of the members whose messages come without a notification. */
    QSet<QString> mutedMembers;
    /** The keys of the members whose messages and voice this device does not show. */
    QSet<QString> hiddenMembers;
    /**
     * KHANDAQ (10.12.2026, docs/SOUNDS.md rule 11): the group's muted_until and its own sound, which
     * the line under Mute notifications says (AirMuteMenu::stateText).
     */
    qint64 mutedUntil = 0;
    QString chatSound;
    /** The contacts the Invite list offers. */
    QVector<Air::InviteCandidate> candidates;
    /**
     * KHANDAQ (26.11.2026): the members who are our contacts too, by their key in the group: the
     * contact behind each (Air::LocalStore::MemberContact), whose whole ID may be known.
     */
    QHash<QString, Air::LocalStore::MemberContact> memberContacts;
    /**
     * KHANDAQ (inbox #81): the photos of those contacts, by the member's key, which their rows
     * show; a member without one keeps the initials.
     */
    QHash<QString, QPixmap> memberPhotos;
    /**
     * KHANDAQ (task 16, stage 3, part 2): the value of the row Wallpaper, the group's own wallpaper
     * by the names of the row of Appearance, or Same as all chats (AirWallpaperPage::chatValueOf).
     */
    QString wallpaper;
};

/**
 * The dossier of a group (E14): a fold panel over the conversation, as high as the column lets it
 * be, so the members have room. In order: the group with its counts; your name in the group, which
 * Enter or leaving the field sets and Esc takes back; your role in words; who gets
 * a message now (or the members, while you may not write), by role and online first, with a search
 * from 20 members; the group key with Copy, Invite and QR and who can join; notifications; Leave
 * the group with its consequence. A member's row opens what may be done to them, each asked once.
 * KHANDAQ (GRP-30, docs/LINKS.md section 5): under the key and Invite, the group's link, as on the
 * phones: Copy link, and Share link with what Share profile offers, the invitation and the QR code
 * as a picture and as a file; the QR code is the link, also of a group we left; under them, while
 * the group has a password, that the link does not carry it.
 * KHANDAQ (inbox #105): of an open group the members are all this device has seen; in every group
 * the ones not seen for long stand at the end, under a heading of their own.
 * A group by invitation only shows no key, only that members join by invitation, and Invite; the
 * founder alone has the switch that opens it to anyone with the key (asked once) or closes it.
 * KHANDAQ (parity GRP-05): under it, who can write, who renames the group, its password and its
 * member limit (AirGroupSetup).
 */
class AirGroupDossier : public AirFoldPanel
{
    Q_OBJECT
public:
    explicit AirGroupDossier(QWidget* parent);
    ~AirGroupDossier() override;

    /**
     * KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rule 1): the question of Leave the group, over
     * the window of anchor, from the dossier and from the menu of the group's row: "Leave %1?" with
     * name, what leaving means for a group open to anyone with its key or by invitation only, then
     * Leave and keep the history and Leave and delete the history in the danger colours, and Cancel,
     * which Enter and Esc choose. onLeave runs with whether the history stays.
     */
    static AirDialog* askLeave(QWidget* anchor, const QString& name, bool open,
                               std::function<void(bool keepHistory)> onLeave);
    /** KHANDAQ (GRP-19, section 8, rule 5): "Delete %1?", what goes, Delete and Cancel. */
    static AirDialog* askDelete(QWidget* anchor, const QString& name, std::function<void()> onDelete);

    void setInfo(const AirGroupInfo& info);
    /**
     * KHANDAQ (GRP-30): Save QR code of Share link, once its dialog gave path: the picture of Copy
     * QR code goes there, and a toast says so, or a notice that it could not.
     */
    void applySaveQr(const QString& path);
    /**
     * Where Save QR code of Share link puts the picture: the system's save dialog (QFileDialog),
     * which gives a name typed without .png the suffix; the tests stand in. An empty path is no
     * choice.
     */
    std::function<QString(QWidget* parent, const QString& title, const QString& path,
                          const QString& filter)>
        askPath;
    const AirGroupInfo& groupInfo() const;
    /**
     * KHANDAQ (parity MSG-14, 02.12.2026): the panel "Files" of the history section opens over the
     * dossier, as on iOS; the chat tells it where its files come from.
     */
    AirAttachmentsPanel* attachments() const;
    /**
     * The menu of one member at globalPos: under their row here, and under their name in the
     * transcript (KHANDAQ 0.2.58). KHANDAQ (GRP-02, docs/GROUP-SETTINGS.md section 7, rule 2): the
     * items of Air::memberItems in their order, the role items and Remove after a separator and
     * each asked once; a menu with no item does not open. groupInfo says your role, whom you muted
     * or hid and who are contacts. A member who is not in the group now (present false), or whom
     * toxcore does not list now (Air::GroupMember::listed false, KHANDAQ inbox #50), gets what a
     * key still allows: never a private message, a role or Remove.
     */
    void showMemberMenu(const Air::GroupMember& member, const QPoint& globalPos,
                        const AirGroupInfo& groupInfo, bool present = true);
    /**
     * KHANDAQ (GRP-02): what the menu of a member reads of them (Air::MemberFacts): toxcore lists
     * them while present and listed, their key, whether they are a contact (groupInfo.memberContacts)
     * with an ID known, whether this device mutes or hides them, the name they gave themselves, their
     * role and ours.
     */
    static Air::MemberFacts memberFacts(const Air::GroupMember& member, const AirGroupInfo& groupInfo,
                                        bool present);
    /**
     * KHANDAQ (GRP-02): what an item of the member's menu does, from their menu or their own page:
     * a role item or Remove asks once, Copy ID copies, What is this bot? opens its window, Key and
     * link asks for the member's page (memberPageRequested), the others go by the signals below.
     */
    void runMemberItem(const Air::GroupMember& member, Air::MemberItem item,
                       const AirGroupInfo& groupInfo);
    /**
     * KHANDAQ (names, 30.11.2026, NAMES.md §3.5): Fix of the name band for our name here, kept from
     * before the name rules: the field takes that name as the rules clean it, and the error of the
     * name under it (of the empty field when nothing is left). Nothing is asked until Enter.
     */
    void offerSelfNameFix();
#ifdef KHANDAQ_SCREENSHOT_HOOK
    /** Test builds only: the question before an action on a member, as their menu asks it. */
    void askForShots(const Air::GroupMember& member, Air::MemberAction action);
#endif

signals:
    void renameRequested();
    /**
     * KHANDAQ (10.12.2026, docs/SOUNDS.md rule 11): Mute notifications was clicked; the group opens
     * its menu, the one of the list and of the bell (AirMuteMenu), at globalPos.
     */
    void notificationsMenuRequested(const QPoint& globalPos);
    /**
     * Leaving was confirmed. KHANDAQ (GRP-19): keepHistory, Leave and keep the history; else the group
     * goes from this device with its history (section 8, rule 3).
     */
    void leaveRequested(bool keepHistory);
    /** KHANDAQ (GRP-19, section 8, rule 5): Delete of a group we left was confirmed. */
    void deleteRequested();
    /** A change of role or a removal was confirmed. */
    void memberActionRequested(const Air::GroupMember& member, Air::MemberAction action);
    void writePrivatelyRequested(const Air::GroupMember& member);
    /** KHANDAQ (26.11.2026): "Add to contacts" on a member who is not a contact. */
    void addContactRequested(const Air::GroupMember& member);
    /** KHANDAQ (26.11.2026): "Open the conversation" with the contact a member is. */
    void openContactRequested(const QString& contactKey);
    void memberMuteRequested(const Air::GroupMember& member, bool muted);
    /** KHANDAQ (GRP-02, rule 5): Key and link: the chat opens the member's own page. */
    void memberPageRequested(const Air::GroupMember& member);
    void memberHideRequested(const Air::GroupMember& member, bool hidden);
    void inviteRequested(const QVector<Air::InviteCandidate>& chosen);
    /** The founder chose who can join; the switch shows the change once setInfo brings it. */
    void privacyChangeRequested(Air::GroupPrivacy privacy);
    /** KHANDAQ (parity GRP-05): the changes of AirGroupSetup, shown once setInfo brings them. */
    void voiceChangeRequested(Air::GroupVoice voice);
    void topicLockChangeRequested(bool locked);
    void passwordChangeRequested(const QString& password);
    void peerLimitChangeRequested(int limit);
    /** KHANDAQ (inbox #137, 04.12.2026): AirGroupSetup::newMemberHistoryChosen. */
    void newMemberHistoryChosen(const QByteArray& groupChatId, bool visible);
    /** KHANDAQ (task 46, GRP-31): AirGroupSetup::hiddenListChosen. */
    void hiddenListChosen(const QByteArray& groupChatId, bool hidden);
    /** KHANDAQ (task 31): AirGroupSetup::autoDeleteMenuRequested. */
    void autoDeleteMenuRequested(const QPoint& globalPos);
    /** KHANDAQ (parity GRP-05): "Enter password" on a group that refused ours. */
    void passwordAsked();
    /** KHANDAQ (parity GRP-06): each asked once; clearing folds the dossier. */
    void clearHistoryRequested();
    /** KHANDAQ (task 16, stage 3, part 2): Wallpaper was clicked; the dossier is closing. */
    void wallpaperRequested();
    void removeSystemMessagesRequested();
    /** KHANDAQ (parity MSG-14): a file of Attachments was opened, as from the transcript. */
    void fileOpenRequested(const QString& path);
    /**
     * KHANDAQ (beta feedback 2026-11-22): a new name of ours in this group was typed, trimmed and
     * never empty; the field shows the one setInfo brings next. KHANDAQ (names, 30.11.2026): a name
     * the name rules take, as they give it (Names::validateOwnName).
     */
    void selfNameRequested(const QString& name);

protected:
    void arrange(int width) override;
    void aboutToFold() override;
    bool eventFilter(QObject* watched, QEvent* event) override;

private:
    QVBoxLayout* section(QBoxLayout* column, QLabel** title);
    void retranslate();
    void restyle();
    /** KHANDAQ (10.12.2026): the line under Mute notifications, as things stand now. */
    void showMuteState();
    void refreshMembers();
    /** KHANDAQ (inbox #81): each row shows the photo of the contact behind its member, if any. */
    void showMemberPhotos();
    /**
     * KHANDAQ (inbox #52, parity with iOS 29.11): where the list of the members stands on the
     * screen once it starts above it: the first row on the screen whose member keeps their place
     * in the order (in next too, with the same role and presence, and old as before or not), and
     * the top of that row on the screen. Without one the list stays scrolled as far as it was.
     */
    struct ListPlace
    {
        bool held = false;
        Air::GroupMember member;
        int top = 0;
    };
    ListPlace listPlace(const QVector<Air::GroupMember>& next) const;
    /** Lays the rows made again out now, and scrolls the row of place back to where it stood. */
    void keepListPlace(const ListPlace& place);
    void refreshInvite();
    /**
     * KHANDAQ (GRP-30): the group's link with linkName while the group is open to anyone with its
     * key and that is known (privacyKnown), else empty.
     */
    QString groupLink() const;
    /** KHANDAQ (GRP-30): the code of that link, twelve pixels a module, as Share profile's. */
    QImage qrPicture() const;
    /** KHANDAQ (GRP-30): the menu of Share link under it, from its start edge, as Share profile. */
    void showShareMenu();
    void saveQr();
    void confirm(const Air::GroupMember& member, Air::MemberAction action);
    /**
     * KHANDAQ (GRP-02, rule 6): What is this bot?: Automated client, what such a client is with its
     * key in this group, and Copy key.
     */
    void showBotInfo(const Air::GroupMember& member);
    /** Keeps what is typed within the bytes toxcore takes for a name (Air::fitEdit). */
    void keepSelfNameWithin();
    void commitSelfName();
    /** The field shows the name the group has (info.selfName). */
    void revertSelfName();
    /** KHANDAQ (names, 30.11.2026): the note under the field says error, or its hint for none. */
    void showSelfNameError(const QString& error);

    AirGroupInfo info;
    QString query;
    /**
     * KHANDAQ (inbox #55, parity with iOS 29.11): the search was offered while the dossier is open,
     * and stays until it folds.
     */
    bool searchKept = false;
    QBoxLayout* columns = nullptr;

    AirTile* tile = nullptr;
    QLabel* nameLabel = nullptr;
    QLabel* countsLabel = nullptr;
    AirButton* renameButton = nullptr;

    QLabel* selfNameTitle = nullptr;
    AirTextField* selfNameField = nullptr;
    QLabel* selfNameNote = nullptr;
    /** What the field held after the last edit, for Air::fitEdit. */
    QString typedSelfName;
    /** KHANDAQ (names, 30.11.2026): the error under the field, empty while the name passes. */
    AirNameCheck* selfNameCheck = nullptr;
    QString selfNameError;
    /** offerSelfNameFix put a name nobody typed yet in the field: leaving it asks nothing. */
    bool selfNameFixOffered = false;

    QLabel* roleTitle = nullptr;
    QLabel* roleText = nullptr;
    /** KHANDAQ (task 32, docs/COMMUNITY-HINT.md section 2): what Khandaq Community is, while we are in it. */
    QLabel* communityTitle = nullptr;
    QLabel* communityWords = nullptr;

    QLabel* membersTitle = nullptr;
    QLabel* membersNote = nullptr;
    AirTextField* search = nullptr;
    QWidget* membersHolder = nullptr;
    QVBoxLayout* membersList = nullptr;
    /** KHANDAQ (inbox #105): over the old ones among the rows and made with them; null without. */
    QLabel* oldTitle = nullptr;
    /** KHANDAQ (task 46, GRP-31, rule 18): under the rows, while a hidden list leaves some out. */
    QLabel* membersHidden = nullptr;
    /** The roster the rows show now, so a refresh that changes nothing keeps them. */
    QVector<Air::GroupMember> shownMembers;
    /** KHANDAQ (UX-1, 03.12.2026): whether the rows shown say presence (AirGroupInfo::network). */
    bool shownPresence = true;
    /** KHANDAQ (GRP-19): the rows shown are of a group we left, and open nothing. */
    bool shownLeft = false;

    QLabel* keyTitle = nullptr;
    QLabel* keyText = nullptr;
    QLabel* keyHidden = nullptr;
    QLabel* privacyTitle = nullptr;
    QLabel* privacyText = nullptr;
    /** The founder's switch with its words: shown or hidden whole. */
    QWidget* privacyRow = nullptr;
    QLabel* privacySwitchLabel = nullptr;
    AirSwitch* privacySwitch = nullptr;
    QLabel* privacyNote = nullptr;
    AirGroupSetup* setup = nullptr;
    AirButton* copyButton = nullptr;
    AirButton* inviteButton = nullptr;
    AirButton* qrButton = nullptr;
    /** KHANDAQ (GRP-30): Copy link and Share link, shown or hidden whole. */
    QWidget* linkRow = nullptr;
    AirButton* copyLinkButton = nullptr;
    AirButton* shareLinkButton = nullptr;
    QLabel* linkPasswordNote = nullptr;

    QWidget* inviteBox = nullptr;
    QLabel* inviteNote = nullptr;
    AirInviteList* inviteList = nullptr;
    AirButton* sendInvites = nullptr;
    AirButton* cancelInvites = nullptr;
    QLabel* inviteWhy = nullptr;

    QLabel* historyTitle = nullptr;
    AirButton* filesButton = nullptr;
    AirAttachmentsPanel* attachmentsPanel = nullptr;
    AirButton* systemButton = nullptr;
    AirButton* clearButton = nullptr;
    QLabel* historyNote = nullptr;
    QLabel* notifyTitle = nullptr;
    AirButton* muteButton = nullptr;
    QLabel* mutedNote = nullptr;
    /** The line says it again when a mute for a time ends, for which nothing else runs. */
    QTimer muteEnds;
    QLabel* wallpaperTitle = nullptr;
    AirButton* wallpaperButton = nullptr;

    AirButton* leaveButton = nullptr;
    QLabel* leaveNote = nullptr;
};

/**
 * Private messages with one member of a group (E13): what "Write to a moderator" and "Write
 * privately" open. toxcore keeps none of them, so this device keeps the last ones
 * (Air::LocalStore::privateLimit) and the panel says so. It folds over the conversation like the
 * dossier.
 */
class AirPrivateThread : public AirFoldPanel
{
    Q_OBJECT
public:
    explicit AirPrivateThread(QWidget* parent);
    ~AirPrivateThread() override;

    /** Shows the conversation with a member: their name and their key in this group. */
    void showMember(const QString& name, const QString& peerKey);
    /**
     * KHANDAQ (26.11.2026): whether the member is our contact too: the panel then offers "Open the
     * conversation" in place of "Add to contacts". KHANDAQ (GRP-02): and their key in the group,
     * its sentence and Copy key are left out (DESIGN-contact-ids.md section 2): a contact is a
     * confirmed link (docs/DESIGN-group-member-proof.md section 6).
     */
    void setContact(bool contact);
    /**
     * KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 22): whether Add to contacts is
     * offered for the member: not while the group's list is hidden from us and they are neither its
     * founder nor a moderator. Their key stays, its sentence without "Use Add to contacts.".
     */
    void setContactOffered(bool offered);
    QString peerKey() const;
    QString peerName() const;
    /** The messages kept so far, oldest first. */
    void setLines(const QVector<Air::LocalStore::PrivateLine>& lines);
    /** The message went: the field empties. */
    void sent();
    /** toxcore refused the message: the text stays and the panel says why. */
    void failed();
    /**
     * Whether you may write here. An observer may not, not even privately: toxcore refuses the
     * message and the other side drops it. The field then gives way to the reason; the messages
     * of the member still come in.
     */
    void setWritable(bool writable, const QString& reason = QString());
    bool isWritable() const;
    /** Puts the keyboard in the field. */
    void focusField();

signals:
    void sendRequested(const QString& peerKey, const QString& text);
    /** KHANDAQ (26.11.2026): "Add to contacts", or "Open the conversation" for a contact. */
    void addContactRequested(const QString& peerKey);
    void openContactRequested(const QString& peerKey);

protected:
    void aboutToFold() override;

private:
    void retranslate();
    void restyle();
    void rebuildLines();
    void refreshSend();
    void send();

    QString name;
    QString key;
    QVector<Air::LocalStore::PrivateLine> lines;

    QLabel* titleLabel = nullptr;
    QLabel* noteLabel = nullptr;
    QLabel* emptyLabel = nullptr;
    QWidget* linesHolder = nullptr;
    QVBoxLayout* linesList = nullptr;
    AirTextField* field = nullptr;
    QLabel* counter = nullptr;
    QLabel* errorLabel = nullptr;
    QLabel* blockedLabel = nullptr;
    AirButton* sendButton = nullptr;
    bool writable = true;
    /** KHANDAQ (26.11.2026): the member's key in this group, which adds nobody as a contact. */
    QLabel* keyTitle = nullptr;
    QLabel* keyText = nullptr;
    QLabel* keyNote = nullptr;
    AirButton* copyKeyButton = nullptr;
    AirButton* contactButton = nullptr;
    bool contact = false;
    bool contactOffered = true;
    /** KHANDAQ (GRP-02): the key, its sentence and Copy key while the member is not a contact. */
    void showKeyBox();
};
