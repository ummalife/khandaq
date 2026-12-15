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

#include "src/core/icorenewmemberhistory.h"
#include "src/core/toxfile.h"
#include "src/core/toxpk.h"
#include "src/model/air/airnewmemberhistory.h"

#include <QByteArray>
#include <QElapsedTimer>
#include <QHash>
#include <QObject>
#include <QPointer>
#include <QString>
#include <QTimer>
#include <QVector>

#include <functional>
#include <memory>

namespace Air {
class LocalStore;
}

/**
 * KHANDAQ (inbox #137, 04.12.2026): the history for new members on the desktop
 * (docs/DESIGN-history-new-members.md), on the thread of the window, over what toxcore gives
 * (ICoreNewMemberHistory), the first-hand rows of the history and the local store:
 * - it serves: the last 130 minutes of a public group to a member who asks with 01 01 (rule 37),
 *   and the window a new member asks with 02 60 (section 3), one serve at a time;
 * - it asks, as a new member: the lowest key online, then the next (rules 15 to 20), and takes the
 *   previews and voice notes of a serve (rules 31 and 32); the texts and the small files of a serve
 *   come through Core, under the window of the open session;
 * - it keeps the founder's setting (02 66, rule 6) and tells it.
 * The rules themselves are Air::NewMemberHistory's.
 */
class NewMemberHistoryService : public QObject
{
    Q_OBJECT
public:
    /** A first-hand row of a group as the history keeps it (History::firstHandRows). */
    struct ServedRow
    {
        qint64 timeMs = 0;
        /** The author's key in the group. */
        QByteArray author;
        QString authorName;
        /** The id the group gave a text (4 bytes, big-endian), 0 for a file. */
        quint32 messageId = 0;
        bool isFile = false;
        QString text;
        /** The 32-byte id a file had in the group. */
        QByteArray fileId;
        QString fileName;
        QString filePath;
        qint64 fileSize = 0;
        /**
         * KHANDAQ (15.12.2026): what the file was when it came whole or went
         * (History::FirstHandRow::fileStamp); unknown for a row kept before that.
         */
        ToxFile::Stamp fileStamp;
        /**
         * KHANDAQ (task 31, docs/AUTO-DELETE.md section 8, rule 1): the end of the row (02 68),
         * which goes privately right before it, as it came; empty for a row without one.
         */
        QByteArray endBefore;
    };
    /**
     * The first-hand rows of a group from fromMs (inclusive) to untilMs (exclusive), the newest
     * `newest` of them (all for 0), oldest first.
     */
    using RowSource = std::function<QVector<ServedRow>(const QByteArray& chatId, qint64 fromMs,
                                                       qint64 untilMs, int newest)>;
    /** When this profile began to keep first-hand marks, in seconds since 1970 (rule 21). */
    using MarksSince = std::function<qint64()>;
    /** The store changed: it is written a moment later (AirLocal::newMemberHistoryChanged). */
    using StoreChanged = std::function<void()>;

    /** The times of the contract, shorter in the tests. */
    struct Timing
    {
        /** The wait before a new member asks (rule 16) and a founder tells a member (rule 6). */
        int askLeastMs = 5000;
        int askSpreadMs = 6000;
        int answerWaitMs = static_cast<int>(Air::NewMemberHistory::answerWaitMs);
        int stallMs = static_cast<int>(Air::NewMemberHistory::stallMs);
        /** A row of a 02 60 serve (rule 23). */
        int rowLeastMs = 100;
        int rowSpreadMs = 100;
        /** A row of a 01 01 serve (rule 37). */
        int recentLeastMs = 300;
        int recentSpreadMs = 300;
        /** A member who asks 01 01 again within this is not served again (rule 37). */
        int recentRepeatMs = 20000;
        /** toxcore refused a packet: tried again after this, so many times (rule 23). */
        int retryMs = 1000;
        int retries = 10;
        /** The pace of the parts of a voice note (docs/LARGE-FILES.md). */
        int directBytesPerSecond = 512 * 1024;
        int relayedBytesPerSecond = 64 * 1024;
    };

    NewMemberHistoryService(ICoreNewMemberHistory& net, Air::LocalStore& store,
                            StoreChanged storeChanged, RowSource rows, MarksSince marksSince,
                            QObject* parent = nullptr);
    ~NewMemberHistoryService() override;
    NewMemberHistoryService(const NewMemberHistoryService&) = delete;
    NewMemberHistoryService& operator=(const NewMemberHistoryService&) = delete;

    void setTiming(const Timing& timing);

    /** Whether a serve of 02 60 is under way on this device (rule 22: one at a time). */
    bool serving() const;

public slots:
    /** Core::groupJoinedAsNewMember: an attempt waits for a member online (rules 8 and 16). */
    void onJoinedAsNewMember(int group, const QByteArray& chatId);
    /** This device left the group: what was kept for it goes. */
    void onLeft(const QByteArray& chatId);
    /** Core::groupPeerCameOnline. */
    void onPeerCameOnline(int group, const ToxPk& member);
    /** Core::groupPeerlistChanged: a member asked or serving may be gone (rules 17 and 18). */
    void onPeersChanged(int group);
    /** Core::newMemberHistoryPacket. */
    void onPacket(int group, const ToxPk& member, const QByteArray& packet, bool fromFounder);
    /** Core::groupHistoryAsked: the last 130 minutes (rule 37). */
    void onHistoryAsked(int group, const ToxPk& asker);
    /** Core::historySessionRowTaken: a row of the open serve was kept (rule 19). */
    void onSessionRowTaken(int group, quint32 session, qint64 time, qint64 bytes);
    /**
     * The founder chose on this device (the control of the group's settings): kept, and told to
     * the group (rule 6). Nothing for Khandaq Community or a member who is not the founder.
     */
    void onSettingChosen(const QByteArray& chatId, bool visible);

signals:
    /** A serve of 02 60 ended here: how many rows went and how (for the log and the tests). */
    void serveEnded(const QByteArray& chatId, const ToxPk& asker, int status, int rows);
    /** An attempt of a new member is over (rule 20). */
    void attemptOver(const QByteArray& chatId);
    /** KHANDAQ (task 31, docs/AUTO-DELETE.md section 8 rule 1, version 2.1): a file of the serve
     * of the member serverHex (a preview or a voice note) is stored next, by its id: only that
     * member's relayed end may name it. */
    void servedRow(int group, const QByteArray& author, const QByteArray& fileId,
                   const QString& serverHex);

private:
    struct Job;
    struct Session;
    struct Attempt;

    // The server.
    void answerRequest(int group, const QByteArray& chatId, const ToxPk& asker,
                       const Air::NewMemberHistory::Request& request);
    QVector<Air::NewMemberHistory::Row> rowsOf(const QVector<ServedRow>& stored) const;
    qint64 coverFrom(const QByteArray& chatId) const;
    void runJob(const std::shared_ptr<Job>& job);
    void sendStep(const std::shared_ptr<Job>& job, const QByteArray& packet, int delayMs,
                  int tries);
    void finishJob(const std::shared_ptr<Job>& job, bool stopped);
    QVector<QByteArray> packetsOf(const Job& job, const ServedRow& row, int form) const;

    // The new member.
    void wake(const QByteArray& chatId);
    void askNext(Attempt& attempt);
    void onAnswer(Attempt& attempt, const ToxPk& member, const Air::NewMemberHistory::Answer& answer);
    void onPreview(Attempt& attempt, int group, const Air::NewMemberHistory::Preview& preview);
    void onVoice(Attempt& attempt, const Air::NewMemberHistory::Voice& voice);
    void onPart(Attempt& attempt, int group, const Air::NewMemberHistory::Part& piece);
    void ended(Attempt& attempt, int status);
    void restartStall(Attempt& attempt);
    /** By value: the attempt that holds the id may go on the way. */
    void over(const QByteArray chatId);
    void drop(const QByteArray chatId);
    bool sessionFits(const Attempt& attempt, qint64 bytes) const;
    /**
     * KHANDAQ (05.12.2026): a row of the open serve was stored, a text or a file the node kept or a
     * preview or a voice note the service delivered: counted in got, its bytes and its time
     * (rule 19).
     */
    void stored(Attempt& attempt, qint64 time, qint64 bytes);
    bool inSessionWindow(const Attempt& attempt, qint64 ts) const;

    // The setting.
    int heldSetting(const QByteArray& chatId) const;
    void tellSettingLater(int group, const QByteArray& chatId, const ToxPk& member);

    void saved();
    int randomMs(int least, int spread) const;
    static qint64 nowMs();

    ICoreNewMemberHistory& net;
    Air::LocalStore& store;
    StoreChanged storeChanged;
    RowSource rows;
    MarksSince marksSince;
    Timing timing;
    /** The serve of 02 60 under way (rule 22), if any. */
    std::shared_ptr<Job> serve;
    /** The monotonic clock of recentAsks. */
    QElapsedTimer clock;
    /** When each member last asked 01 01 of each group: chat id + key, monotonic ms. */
    QHash<QByteArray, qint64> recentAsks;
    /** The attempts of this run, by chat id. */
    QHash<QByteArray, std::shared_ptr<Attempt>> attempts;
};
