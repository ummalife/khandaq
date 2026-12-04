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

/**
 * Whether a file that came whole in a group goes to the download folder at once, as in every
 * group, or waits for a tap: in Khandaq Community, where strangers write, the files of others
 * wait, whatever the download setting says (item 6). A relayed file (history sync) is never
 * fromSelf: the key it names is what the member who relayed it says, and every member sees ours.
 */
bool savesFileAtOnce(const QByteArray& groupChatId, bool fromSelf, bool relayed);

/**
 * KHANDAQ (task 14, desktop part 2): whether a file of another member of Khandaq Community comes by
 * itself, to be held until Show (HeldFiles): one of up to 200 MiB, which every member can get (v1).
 * One over it waits for a tap, which fetches it from its sender, as on Android
 * (docs/LARGE-FILES.md section 2): a file of 2 GiB is not held on every computer in the group.
 */
bool heldWhenItComes(qint64 sizeBytes);

/**
 * The files of Khandaq Community that came and wait for a tap. The group file packets push every
 * byte to every member, so the files are here already: they are held out of the download folder,
 * their entries shown without a picture until Show moves them there. KHANDAQ (task 14): each in a
 * file of the profile's cache (Widget::heldFilesFolder), never in memory. Up to limitBytes
 * together, the oldest going first to make room; none is kept across a restart, and the window
 * removes the files of those that go.
 */
class HeldFiles
{
public:
    static constexpr qint64 limitBytes = 256LL * 1024 * 1024;

    struct File
    {
        QByteArray groupChatId;
        ToxPk sender;
        /** Its entry in the transcript, which waits; the number is unique while the app runs. */
        ToxFile entry;
        /**
         * KHANDAQ (task 14): where its bytes are, in the profile's cache, and how many. No default
         * here: the build is C++11, where one would end the brace initialization of a File.
         */
        QString path;
        qint64 size;
    };

    /**
     * Whether a file with this id (ToxFile::resumeFileId, the id in its packets) came in this
     * group while the app runs, held, written or gone. An id is one message: a file that comes
     * again under it, by history sync or from another member, is dropped before it has an entry,
     * or it would take over the entry and the history row of the first, and show its own bytes
     * under that entry's Accept.
     */
    bool known(const QByteArray& groupChatId, const QByteArray& fileId) const;
    /**
     * Holds a file whose id is not known, and returns those that went to make room for it, oldest
     * first: their entries stop. A file bigger than limitBytes alone is not held and comes back
     * itself. Its name plays no part: each file is its entry's, by number.
     */
    QVector<File> hold(const File& file);
    /**
     * The file of the entry with this number, left where it is, for Accept to write; false when
     * none is held.
     */
    bool find(uint32_t number, File& file) const;
    /** KHANDAQ (inbox #106): the same by the group and the id of the file in its packets. */
    bool find(const QByteArray& groupChatId, const QByteArray& fileId, File& file) const;
    /** Takes out the file of the entry with this number, once written; false when none is held. */
    bool take(uint32_t number, File& file);
    /**
     * The group is gone: its files go with it, and a join again starts over (known). KHANDAQ
     * (task 14): they are returned, for the window to remove their files.
     */
    QVector<File> forgetGroup(const QByteArray& groupChatId);
    qint64 bytes() const;
    int count() const;

private:
    /** The oldest first. */
    QVector<File> files;
    qint64 total = 0;
    /** The ids of the files that came, by group. */
    QHash<QByteArray, QSet<QByteArray>> knownIds;
};

} // namespace Community
} // namespace Air
