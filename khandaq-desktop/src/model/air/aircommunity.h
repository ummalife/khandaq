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

#include "src/core/toxfile.h"
#include "src/core/toxpk.h"

#include <QByteArray>
#include <QDateTime>
#include <QHash>
#include <QSet>
#include <QString>
#include <QUrl>
#include <QVector>

#include <functional>

namespace Air {

class LocalStore;

/**
 * KHANDAQ (0.2.57): Report, on a message someone wrote in a group, any group (SPEC-community,
 * part B, item 5): a mail to support for the person to send from their own mail app. App Review
 * asks for it on iOS (guideline 1.2, content from strangers), and every platform has it.
 */
struct GroupReport
{
    QString groupName;
    /**
     * The author's key in the group, in hexadecimal; the mail names its first 8 characters. Empty
     * when nobody vouches for it, as for a file a member relayed: the mail says unknown.
     */
    QString authorKey;
    /** When the message was written. */
    QDateTime time;
    QString text;
};

/** Where reports go. */
constexpr char reportAddress[] = "support@khandaq.org";
/**
 * The text of the message goes up to this many characters, as a person counts them: a flag, an
 * emoji joined of several or a letter with its marks is one, and none is cut in half.
 */
constexpr int reportTextLimit = 500;
/**
 * The whole mailto, encoded, goes up to this many characters: past about 2083 Outlook and
 * ShellExecute on Windows refuse a mail or cut it. Only the text gives way, by whole characters
 * from its end; the group, the author and the time are never cut.
 */
constexpr int reportUrlLimit = 2000;

/**
 * mailto: reportAddress, with a subject that names the group and a body with the group, the
 * author, the time in UTC and the text, each part percent-encoded and its lines ended with CRLF.
 * The text goes up to reportTextLimit characters, as many as keep the mail within reportUrlLimit;
 * a group name that fills the mail alone leaves the text out, and the mail as long as it is.
 * The words of the mail are support's, in English: the person reads them before sending.
 */
QUrl reportMailUrl(const GroupReport& report);

/**
 * KHANDAQ (task 19C, G-20): Settings > Help > Report a problem, a mail to support, the same from
 * every client (Android's SupportActions, iOS's SupportMail): the subject "Khandaq <version>
 * (<system>)", the body the system, the version and toxcore's version, nothing of the person.
 */
struct SupportMail
{
    QString system;
    QString version;
    QString build;
    QString toxcore;

    QString subject() const;
    /** The lines of the mail, ended with LF, then an empty line for the person's words. */
    QString body() const;
    /** mailto: reportAddress, subject and body percent-encoded, the lines ended with CRLF. */
    QUrl url() const;
    /** What is copied when no mail app takes the mail: the address, then the lines of the mail. */
    QString copied() const;
};

/**
 * KHANDAQ (0.2.57): Khandaq Community, the official group of the app (SPEC-community, part B).
 * Every profile joins it once by itself, muted, and never again once the person has left it;
 * otherwise it is a group like any other. Its founder is our bot on khandaq.org, whose state keeps
 * the chat id, so the id is compiled in.
 */
namespace Community {

/** The chat id of the group, 64 hexadecimal characters in upper case. */
constexpr char chatIdHex[] = "CFF1995F235303B88C4EF1CE903DCEDC77CEAC82DD1323DAB2CACD2EF840646F";

/** The chat id as toxcore takes it: 32 bytes. */
QByteArray chatId();
/** Whether a chat id (32 bytes) is that of Khandaq Community. */
bool isCommunity(const QByteArray& groupChatId);

/**
 * The name the group always shows, wherever the name of a group is shown: its row, its chat, the
 * dossier, notifications, the search and the Report mail (the owner, 2026-11-16). Neither its topic
 * nor its name in the group state changes it: the founder's topic once began "Official Khandaq
 * community", and the desktop takes the topic of a saved group for its name until the group state
 * comes (Core::loadGroups). Not translated: it is the name of the group.
 */
constexpr char name[] = "Khandaq Community";

/**
 * KHANDAQ (0.2.60): the photo key of its row (Air::Entry::photoKey): the app's logo stands on its
 * tile instead of initials, on every platform (the owner, 2026-11-18). No public key is spelled so.
 */
constexpr char photoKey[] = "khandaq-community";

/** The name a group shows: name for Khandaq Community, title as it is for any other group. */
QString groupTitle(const QByteArray& groupChatId, const QString& title);

/**
 * Whether to join it now: our node is connected, the profile never joined it by itself before
 * (autoJoinDone) nor left it (left), and it is not in it already, by hand or from an earlier join.
 */
bool shouldAutoJoin(bool connected, bool autoJoinDone, bool left, bool alreadyInGroup);

/**
 * KHANDAQ (05.12.2026, QA): the environment variable that keeps a test profile of a Debug build out
 * of Khandaq Community: set (to anything but empty or "0"), autoJoin joins nothing in that run and
 * marks nothing, so a two-client check on test profiles never shows them to the Community.
 */
constexpr char qaNoCommunityVariable[] = "KHANDAQ_QA_NO_COMMUNITY";

/**
 * Whether a build of this kind skips the join for this value of qaNoCommunityVariable: only a Debug
 * build (debugBuild) with a value set. A Release build never does, whatever the environment says.
 */
bool qaSkipsAutoJoin(bool debugBuild, const QByteArray& value);

/**
 * qaSkipsAutoJoin for this build (a Debug build is one without NDEBUG) and the environment of this
 * process.
 */
bool qaSkipsAutoJoinHere();

/**
 * KHANDAQ (task 32, docs/COMMUNITY-HINT.md rule 10): the environment variable that names, in a Debug
 * build, a group of a test (the QA Community) that the card at the top of a chat and the section of
 * the dossier take for Khandaq Community, and nothing else does: its name, its pin, its files, the
 * auto-join and the marks stay those of any group. Its value is the group's chat id.
 */
constexpr char qaCommunityVariable[] = "KHANDAQ_QA_COMMUNITY";

/**
 * The chat id (32 bytes) value names in a build of this kind: only a Debug build (debugBuild), only 64
 * hexadecimal digits in either case, white space around them allowed. Empty for anything else.
 */
QByteArray qaCommunity(bool debugBuild, const QByteArray& value);

/** qaCommunity for this build (a Debug build is one without NDEBUG) and the environment of this process. */
QByteArray qaCommunityHere();

/**
 * Whether a group (its chat id, 32 bytes) explains itself with the card and the section of the
 * dossier: Khandaq Community, or the group qa names (qaCommunity; empty for none).
 */
bool explainsItself(const QByteArray& groupChatId, const QByteArray& qa);
/** explainsItself for the group qaCommunityHere names. */
bool explainsItself(const QByteArray& groupChatId);

/**
 * What a group's chat and dossier show of the explanation (docs/COMMUNITY-HINT.md sections 1 and 2):
 * the section while the profile is a member of a group that explains itself (not left), and the card
 * as well until Got it set the mark (seen).
 */
struct Hint
{
    bool card = false;
    bool section = false;
};
Hint hintOf(bool explains, bool member, bool seen);

/**
 * Joins it through join when shouldAutoJoin says so, with the marks store keeps. join says whether
 * the group now exists here, toxcore having taken the join. Only then is the join marked done in
 * store; a join that failed leaves store as it was, so the next start or connection tries again.
 * The group keeps its sound (0.2.60; the join of 0.2.57-0.2.59 muted it). True when it joined.
 * KHANDAQ (05.12.2026, QA): nothing is joined or marked when qaSkipsAutoJoinHere says so.
 */
bool autoJoin(LocalStore& store, bool connected, bool alreadyInGroup,
              const std::function<bool()>& join);

/**
 * KHANDAQ (0.2.60): the owner turned the sound of the group on for everybody (2026-11-18). Once per
 * profile the mute the auto-join of an earlier version put on it is lifted; a profile that left the
 * group keeps what it has. A mute the person turned on again by hand cannot be told from the join's:
 * it is lifted all the same, once, and the person may turn it on again for good. True when it
 * lifted a mute; store then needs saving, as it does whenever the mark was new.
 */
bool restoreSound(LocalStore& store);

/**
 * A group was left: when it is Khandaq Community it is never joined by itself again, however it
 * was joined. True when that changed store.
 */
bool noteGroupLeft(LocalStore& store, const QByteArray& groupChatId);

/**
 * A group is in this profile, however it came: by hand, by an invitation, from the save or by
 * itself. When it is Khandaq Community it is never joined by itself again, so the auto-join never
 * runs over a join by hand, nor after a rejoin of it fails and its row goes without a leave. True
 * when that changed store.
 */
bool noteGroupHere(LocalStore& store, const QByteArray& groupChatId);

} // namespace Community
} // namespace Air
