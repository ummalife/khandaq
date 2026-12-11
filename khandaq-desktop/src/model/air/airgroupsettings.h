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

#include <QByteArray>
#include <QHash>
#include <QList>
#include <QString>
#include <QVector>
#include <QtGlobal>

/**
 * KHANDAQ (parity GRP-05, 01.12.2026): the rules of the settings the founder of a group changes and
 * of the password it is joined with, apart from any widget. docs/GROUP-SETTINGS.md says them for
 * every client; its vectors are tools/groups/group_settings_vectors.json.
 */
namespace Air {

/** NGC takes at most 32 bytes of a group's password (TOX_GROUP_MAX_PASSWORD_SIZE). */
constexpr int groupPasswordLimitBytes = 32;

/** NGC keeps the member limit in 16 bits. */
constexpr int groupPeerLimitMax = 65535;

/** The most characters a typed limit may have, leading zeros included. */
constexpr int groupPeerLimitMaxChars = 6;

/**
 * The member limit as typed: decimal digits of any script, with spaces around them, from 1 to
 * 65535. 0 for anything else: a sign, a separator, a letter, too many characters, a number out of
 * range. toxcore takes 0 too, and nobody could join that group then.
 */
int groupPeerLimit(const QString& typed);

/** No new member gets in while as many peers are in the group as its limit allows. */
bool isGroupFull(int peers, int limit);

/**
 * KHANDAQ (GRP-10, 12.12.2026): white space as docs/GROUP-SETTINGS.md section 2, rule 2 says it:
 * Unicode Zs, Zl and Zp, and U+0009 to U+000D. QString::trimmed() takes U+0085 as well, which the
 * other clients keep: the same typed password was another one here.
 */
bool isGroupSettingSpace(uint ucs4);

/** The text without that white space around it; inside it, everything stays as typed. */
QString trimGroupSetting(const QString& typed);

/** The password as it is set and as it is joined with: without the spaces around it. */
QString cleanGroupPassword(const QString& typed);

/** The bytes of the cleaned password; empty for none. */
QByteArray groupPasswordBytes(const QString& typed);

/** Whether the cleaned password is none, or no longer than NGC takes. */
bool groupPasswordFits(const QString& typed);

/** Why the members of a group do not let us in, as toxcore says it (tox_group_join_fail_cb). */
enum class GroupRefusal
{
    Unknown,
    PeerLimit,
    InvalidPassword,
};

/**
 * The groups whose members refused us, by their chat ids: what the person is told, and when the
 * join is tried again by itself. Before, the core reconnected at every refusal, so that a group
 * with another password, or a full one, was asked again and again for as long as the app ran.
 *
 * - A wrong password of a group we were never in (not a member): not tried again until the person
 *   does something about it, or the app starts again. No password of theirs comes by itself.
 * - Any other refusal is tried again after retryDelaysMs, longer each time: the founder may raise
 *   the limit or take back the password a member missed the change of, and one member who was away
 *   refuses by what they know, while the others would let us in.
 */
class GroupJoinRefusals
{
public:
    static constexpr int retryDelays = 4;
    /** After the first refusal, the second, and so on; the last one from then on. */
    static const qint64 retryDelaysMs[retryDelays];

    /** A refusal came. True when the person is told: the first, or one for another reason. */
    bool note(const QByteArray& chatId, GroupRefusal reason, bool member, qint64 nowMs);
    /** Whether the group is not reconnected by itself now. */
    bool holds(const QByteArray& chatId) const;
    /** The groups to try again now; the next try of each is counted from now. */
    QList<QByteArray> takeDue(qint64 nowMs);
    /** Whether the group refused us for its password. */
    bool asksPassword(const QByteArray& chatId) const;
    /** We are in, the group is left, or the person asked for it again. */
    void forget(const QByteArray& chatId);

private:
    struct Refusal
    {
        GroupRefusal reason = GroupRefusal::Unknown;
        /** The refusals for that reason, one after another. */
        int times = 0;
        /** When it is tried again; negative: not by itself. */
        qint64 dueMs = -1;
    };

    QHash<QByteArray, Refusal> refusals;
};

/**
 * The passwords of the groups joined by their ID that did not sync yet, by chat id: what
 * tox_group_join was given, which toxcore does not save before the group synced. The profile keeps
 * them beside the chat ids of those joins (Core::getUnsyncedGroupJoins), one per line: the chat id
 * in hex, a space, the password in hex. Never written to a log.
 */
namespace GroupPasswords {

QString store(const QHash<QByteArray, QByteArray>& passwords);
/** What store() wrote. A line that holds no chat id, or no password that fits, is skipped. */
QHash<QByteArray, QByteArray> parseStore(const QString& stored);

} // namespace GroupPasswords

/**
 * KHANDAQ (GRP-10, 12.12.2026): one group joined by an invitation, step by step, as
 * docs/GROUP-SETTINGS.md section 4, rules 8 and 9, and section 2, rule 6 say, and as
 * tools/groups/build_group_settings_v2.py runs its `invitation` cases (objcTox's
 * OCTGroupPasswordJoin on iOS):
 *
 * - An invitation waits as a card; while the join by its ID that Enter password began waits, it is
 *   the answer that join waits for, taken by itself with the password held, once (9.5).
 * - Join takes it with what was typed (Join with a password), else with the password held for the
 *   group, else with none (rule 8); past 32 bytes nothing is taken (section 2, rule 1).
 * - A refusal for the password drops the password held and offers Enter password (9.2).
 * - Enter password leaves the instance and joins the group by its ID with the password typed, which
 *   is held; the join waits for an invitation while the line of 9.4 names the contact whose
 *   invitation was taken last (9.3, 9.4).
 * - The group synced, or left: nothing of this is kept (reset).
 *
 * Whether a refusal is told, and when it is asked again, are GroupJoinRefusals'. Inviters are the
 * keys of the contacts, as text. Never logged: it holds a password.
 */
class GroupInvitation
{
public:
    /** What the client does at a step (the `actions` of the vectors). */
    enum class Action
    {
        /** The invitation waits as a card. */
        Card,
        /** The invitation is taken (Join). */
        Take,
        /** Taken by itself: the answer a join waits for. */
        TakeByItself,
        /** The instance the invitation began is left. */
        Leave,
        /** The group is joined by its ID. */
        JoinById,
        /** Refused as typed: past 32 bytes. */
        RefuseTooLong,
        /** Refused as typed: Enter password takes none. */
        RefuseEmpty,
    };

    struct Step
    {
        QVector<Action> actions;
        /** What toxcore is given, empty for none; null when nothing is taken or joined. */
        QString password;
    };

    /** The password held beside the chat id: typed on an invitation, or of a join by its ID. */
    QString held;
    /** A join by its ID waits for an invitation, taken by itself (9.5). */
    bool waits = false;
    /** Who sent the invitation on the card. */
    QString card;
    /** Who sent the invitation taken last. */
    QString inviter;
    /** The last refusal was for the password: Enter password is offered (9.2). */
    bool asks = false;
    /** 9.4: who the line asks while the join by its ID waits; empty for a member. */
    QString line;

    /** An invitation from that contact came. */
    Step invited(const QString& from);
    /** Join (typed null) or Join with a password on the card. */
    Step join(const QString& typed);
    /** The members refused the group, for its password or for another reason. */
    void refused(bool forPassword);
    /** Enter password, offered after a refusal for the password only. */
    Step enter(const QString& typed);
    /** The group synced, or was left. */
    void reset();
    /** Nothing is held, waits, is offered or names anyone. */
    bool isEmpty() const;
};

/**
 * KHANDAQ (GRP-10): the joins of 9.3 that wait, kept with the profile beside the joins by ID
 * (Core::getUnsyncedGroupJoins), one per line: the chat id in hex, and, when the line of 9.4 names
 * a contact, a space and that contact's key in hex. A start of the app joins the group by its ID
 * again and waits again (9.6).
 */
namespace WaitingGroupJoins {

QString store(const QHash<QByteArray, QString>& lines);
/** What store() wrote. A line that holds no chat id, or a key that is not one, is skipped. */
QHash<QByteArray, QString> parseStore(const QString& stored);

} // namespace WaitingGroupJoins

/**
 * KHANDAQ (GRP-10, 12.12.2026): what the settings of a group say of its password and its member
 * limit (docs/GROUP-SETTINGS.md section 6, the `view` cases): right after Who can join, before Who
 * can write, to everyone in the group.
 */
struct GroupSettingsView
{
    enum class Password
    {
        None,
        Set,
        /** The members refused ours, and the group takes another: Enter password (rule 4). */
        Refused,
    };

    Password password = Password::None;
    /** The row opens the place of the password, or the field of the limit: the founder's. */
    bool opens = false;
    /** The founder's controls take a change: the group is connected. */
    bool enabled = false;
    /** Enter password stands with the value. */
    bool enterPassword = false;
    /** The row of the limit is there: for the founder, or while there is a number. */
    bool limitRow = false;
    /** 0: no number, toxcore does not know it. */
    int limit = 0;
    /** The notes, in order: "New members will need the password...", then the full group's. */
    bool passwordNote = false;
    bool full = false;
};

/** asksPassword: the members refused our password and the group takes another. */
GroupSettingsView groupSettingsView(bool founder, bool connected, bool hasPassword, int peerLimit,
                                    int peers, bool asksPassword);

/**
 * KHANDAQ (inbox #137, 04.12.2026): what the settings of a group offer of History for new members
 * (docs/DESIGN-history-new-members.md, sections 1 and 6), as Android's NewMemberHistorySetting:
 * the founder alone chooses Visible or Hidden, never for Khandaq Community, and the note under the
 * two choices is the one of the value shown. The value comes from LocalStore
 * (newMemberHistoryHeld); a choice is kept there (chooseNewMemberHistory) and sent as 02 66.
 */
namespace NewMemberHistorySetting {

/** The note under the choices. */
enum class Note
{
    /** New members get up to 500 messages of the last 7 days. */
    Visible,
    /** Hidden, in a group anyone with its key joins: today's history sync still comes. */
    HiddenPublic,
    /** Hidden, in a group by invitation only: nothing earlier comes. */
    HiddenPrivate,
};

/** Offered to the founder alone, never for Khandaq Community (rules 2 and 4). */
bool offered(const QByteArray& groupChatId, bool founder);
/**
 * Whether the control shows Visible for the value held (NewMemberHistory::settingUnknown,
 * settingHidden or settingVisible): a value never heard is Hidden (rule 3).
 */
bool isVisible(int held);
/** publicGroup: anyone with its key joins it (GroupPrivacy::Open). */
Note noteOf(bool visible, bool publicGroup);
/**
 * The words of the note, in the language of the app; the numbers of the visible note,
 * NewMemberHistory::mostRows and the days of windowSeconds, in its digits.
 */
QString noteText(Note note);

} // namespace NewMemberHistorySetting

} // namespace Air
