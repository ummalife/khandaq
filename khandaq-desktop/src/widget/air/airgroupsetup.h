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
#include "src/model/air/airnewmemberhistory.h"

#include <QByteArray>
#include <QString>
#include <QWidget>

#include <functional>

class AirButton;
class AirDialog;
class AirRadioRow;
class AirSecretField;
class AirSwitch;
class AirTextField;
class QLabel;
class QVBoxLayout;

/** What the settings of a group are now, and whether they change here. */
struct AirGroupSetupInfo
{
    /** The founder alone changes them: toxcore refuses anyone else. */
    bool founder = false;
    /** toxcore takes no change while the group is disconnected. */
    bool connected = false;
    /** Khandaq Community keeps its name: the lock of its topic is called so. */
    bool community = false;
    Air::GroupVoice voice = Air::GroupVoice::All;
    bool topicLocked = true;
    /**
     * The founder alone sees it here: KHANDAQ (GRP-10, docs/GROUP-SETTINGS.md section 6, rule 1)
     * empty for anyone else, who is told hasPassword alone.
     */
    QString password;
    /** KHANDAQ (GRP-10): Set or None, said to everyone (section 6). */
    bool hasPassword = false;
    /** 0 while toxcore does not know it. */
    int peerLimit = 0;
    /** Who is in the group as toxcore counts them, you included. */
    int peers = 0;
    /** The group refused our password, and takes another (Core::groupTakesPassword). */
    bool asksPassword = false;
    /**
     * KHANDAQ (GRP-10, section 4, rule 9.4): while the join after Enter password waits for an
     * invitation, the line under Group password (AirStrings::groupJoinWaitsText); empty otherwise.
     */
    QString joinWaits;
    /**
     * KHANDAQ (inbox #137, 04.12.2026): the group's chat id, 32 bytes, which History for new
     * members needs to be offered and names when it changes.
     */
    QByteArray groupChatId;
    /** KHANDAQ (inbox #137): who joins it: the note of Hidden says what a new member gets. */
    Air::GroupPrivacy privacy = Air::GroupPrivacy::InviteOnly;
    /**
     * KHANDAQ (inbox #137): History for new members as this device holds it
     * (Air::LocalStore::newMemberHistoryHeld).
     */
    int newMemberHistory = Air::NewMemberHistory::settingUnknown;
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 9, rule 1): Auto-delete my messages, offered to
     * every member who may write (Air::AutoDelete::offersTimer), never in Khandaq Community; our
     * own period there, in seconds (0, off).
     */
    bool offersAutoDelete = false;
    qint64 autoDeleteOwn = 0;
    /**
     * KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 25): Hide the member list, offered
     * to the founder and the moderators (manager, by toxcore's role of us now), never in Khandaq
     * Community; on while the state this device holds says hidden (listHidden).
     */
    bool manager = false;
    bool listHidden = false;
};

/**
 * KHANDAQ (GRP-10, 12.12.2026, docs/GROUP-SETTINGS.md section 4, rules 9.1 and 9.3): the question
 * with the field of a group's password, as the phones ask it: Join with a password on the card of
 * an invitation, Enter password after the members refused ours. The field Group password, its
 * placeholder "If the founder set one", its characters hidden, refused as it is typed past 32 bytes
 * (the white space around it does not count, section 2), and Join. The core cleans it.
 */
namespace AirGroupPasswordPrompt {

enum class Kind
{
    /** Join with a password: an empty field is Join. */
    Invitation,
    /** Enter password: Join stays off while the field is empty, the group refused ours. */
    Enter,
    /** Enter password in a group this device synced: it is first told it joins as a new member. */
    EnterAsNewMember,
};

/** Asks over the window of anchor; Join hands onJoin what was typed. Null when no dialog came. */
AirDialog* ask(QWidget* anchor, Kind kind, std::function<void(const QString& typed)> onJoin);
/** Whether Join is on for what the field holds. */
bool canJoin(const QString& typed, Kind kind);

} // namespace AirGroupPasswordPrompt

/**
 * KHANDAQ (parity GRP-05): the settings of a group the founder changes, in the dossier (E14) as on
 * Android and iOS: its password and its member limit, then who can write and who renames the group
 * (KHANDAQ GRP-10: in the order of docs/GROUP-SETTINGS.md section 6, right after Who can join). The
 * password says Set or None to everyone, and the founder's field stands under that value. The
 * members see them in words, without the password itself. Each control shows what toxcore holds: a
 * choice goes back until setInfo brings it, and what is typed in a field stays while it is not
 * saved (revert takes it back). docs/GROUP-SETTINGS.md has the rules.
 *
 * KHANDAQ (inbox #137, 04.12.2026): and, to the founder alone and never for Khandaq Community,
 * History for new members (docs/DESIGN-history-new-members.md, section 1): Visible or Hidden, with
 * the note of the value shown under them. It is no state of toxcore but this device's: a choice
 * shows at once and is told by newMemberHistoryChosen; setInfo brings the value held.
 */
class AirGroupSetup : public QWidget
{
    Q_OBJECT
public:
    explicit AirGroupSetup(QWidget* parent = nullptr);
    ~AirGroupSetup() override;

    void setInfo(const AirGroupSetupInfo& info);
    /** What was typed and not saved goes, and the password is hidden again. */
    void revert();

signals:
    void voiceChangeRequested(Air::GroupVoice voice);
    void topicLockChangeRequested(bool locked);
    /** Cleaned; empty takes the password off. */
    void passwordChangeRequested(const QString& password);
    void peerLimitChangeRequested(int limit);
    /** "Enter password" on a group that refused ours. */
    void passwordAsked();
    /**
     * KHANDAQ (inbox #137, 04.12.2026): the founder chose History for new members while the
     * group is connected: the receiver keeps the choice on this device
     * (Air::LocalStore::chooseNewMemberHistory) and sends it to the group (02 66, rule 6).
     */
    void newMemberHistoryChosen(const QByteArray& groupChatId, bool visible);
    /** KHANDAQ (task 31): Auto-delete my messages was clicked: the choices open at globalPos. */
    void autoDeleteMenuRequested(const QPoint& globalPos);
    /**
     * KHANDAQ (task 46, GRP-31, rule 25): the founder or a moderator turned Hide the member list on
     * (hidden) or off while the group is connected; the switch shows the change once setInfo brings
     * it (GroupHiddenListService::change).
     */
    void hiddenListChosen(const QByteArray& groupChatId, bool hidden);

private:
    QVBoxLayout* section(QWidget** box, QLabel** title);
    void retranslate();
    void restyle();
    void refresh();
    /** KHANDAQ (GRP-10): Set or None: what the group holds, said to everyone. */
    bool hasPassword() const;
    void refreshPassword();
    void refreshLimit();
    /** KHANDAQ (inbox #137): History for new members, offered or hidden whole. */
    void refreshNewMemberHistory();
    /** KHANDAQ (task 31): the row of our own timer, as info holds it. */
    void refreshAutoDelete();
    /** KHANDAQ (task 46, GRP-31): Hide the member list, offered or hidden whole. */
    void refreshHiddenList();
    void choose(Air::GroupVoice voice);
    void chooseNewMemberHistory(bool visible);
    void savePassword();
    void saveLimit();

    AirGroupSetupInfo info;

    QWidget* writeBox = nullptr;
    QLabel* writeTitle = nullptr;
    QLabel* writeText = nullptr;
    AirRadioRow* allRow = nullptr;
    AirRadioRow* moderatorsRow = nullptr;
    AirRadioRow* founderRow = nullptr;

    QWidget* lockBox = nullptr;
    QLabel* lockLabel = nullptr;
    AirSwitch* lockSwitch = nullptr;

    QWidget* passwordBox = nullptr;
    QLabel* passwordTitle = nullptr;
    QLabel* passwordText = nullptr;
    /** KHANDAQ (GRP-10): the line of 9.4 while the join after Enter password waits. */
    QLabel* passwordWaits = nullptr;
    AirSecretField* passwordField = nullptr;
    QLabel* passwordNote = nullptr;
    AirButton* passwordSave = nullptr;
    AirButton* passwordRemove = nullptr;
    AirButton* passwordEnter = nullptr;
    /** The field holds what was typed, not what the group has. */
    bool passwordTyped = false;

    QWidget* limitBox = nullptr;
    QLabel* limitTitle = nullptr;
    QLabel* limitText = nullptr;
    AirTextField* limitField = nullptr;
    QLabel* limitNote = nullptr;
    AirButton* limitSave = nullptr;
    bool limitTyped = false;
    /** The note says what a limit is: what was typed is none, and was asked to be saved. */
    bool limitRefused = false;

    /** KHANDAQ (inbox #137): History for new members. */
    QWidget* historyBox = nullptr;
    QLabel* historyTitle = nullptr;
    AirRadioRow* historyVisibleRow = nullptr;
    AirRadioRow* historyHiddenRow = nullptr;
    QLabel* historyNote = nullptr;

    /**
     * KHANDAQ (task 46, GRP-31): Hide the member list, its note, and why it waits while the group
     * is not connected, to a moderator: the founder's note under the settings says it.
     */
    QWidget* hiddenListBox = nullptr;
    QLabel* hiddenListLabel = nullptr;
    AirSwitch* hiddenListSwitch = nullptr;
    QLabel* hiddenListNote = nullptr;
    QLabel* hiddenListOffline = nullptr;

    /** KHANDAQ (task 31): Auto-delete my messages, after History for new members. */
    QWidget* autoDeleteBox = nullptr;
    QLabel* autoDeleteTitle = nullptr;
    AirButton* autoDeleteButton = nullptr;

    QLabel* footNote = nullptr;
};
