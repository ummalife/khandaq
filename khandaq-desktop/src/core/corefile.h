/*
    Copyright © 2015-2019 by The qTox Project Contributors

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

#include <tox/tox.h>

#include "toxfile.h"
#include "src/core/core.h"
#include "src/core/toxpk.h"
#include "src/model/air/airlargefiles.h"
#include "src/model/status.h"

#include "util/compatiblerecursivemutex.h"

#include <QHash>
#include <QMutex>

#include <atomic>
#include <QObject>
#include <QSet>
#include <QString>

#include <cstddef>
#include <cstdint>
#include <functional>
#include <memory>

struct Tox;
class CoreFile;

using CoreFilePtr = std::unique_ptr<CoreFile>;

class CoreFile : public QObject
{
    Q_OBJECT

public:
    void handleAvatarOffer(uint32_t friendId, uint32_t fileId, bool accept, uint64_t filesize);
    static CoreFilePtr makeCoreFile(Core* core, Tox* tox, CompatibleRecursiveMutex& coreLoopLock);

    /**
     * fileId: KHANDAQ (0.2.57), the Tox file id the file had before (Send again), so its receiver
     * can go on with what it has of it; empty for a new file, which toxcore gives an id of its own.
     * replyHeader: KHANDAQ (28.11.2026), the head of the reply it goes as (ToxFile::replyHeader).
     */
    void sendFile(uint32_t friendId, QString filename, QString filePath, long long filesize,
                  const QByteArray& fileId = QByteArray(),
                  const QString& replyHeader = QString());
    void sendAvatarFile(uint32_t friendId, const QByteArray& data);
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 6, rule 2): what goes to the friend right
     * before each offer of a file of ours (the end of a file sent under the timer); empty for
     * nothing. With it set, a new file takes an id made here, so that its end can name it first.
     */
    using BeforeOffer =
        std::function<QByteArray(const ToxPk& friendPk, const QByteArray& fileId, qint64 offeredMs)>;
    void setBeforeOffer(BeforeOffer before);
    void pauseResumeFile(uint32_t friendId, uint32_t fileId);
    void cancelFileSend(uint32_t friendId, uint32_t fileId);

    void cancelFileRecv(uint32_t friendId, uint32_t fileId);
    void rejectFileRecvRequest(uint32_t friendId, uint32_t fileId);
    /**
     * Accepts an offer of a file to path. KHANDAQ (0.2.57): it is written to its part
     * (Air::partFilePath) until all of it is here, and takes path only then; a part there already,
     * which may still go on, gives it the next free name beside.
     * KHANDAQ (0.2.91): offerId, the Tox file id of the offer the answer is for, where one is
     * given: the answer goes only while the file under that number is still that offer, waiting
     * for one. The window answers a while after the offer came (Widget::dispatchFile), and by then
     * the offer may have ended and another taken its number.
     */
    void acceptFileRecvRequest(uint32_t friendId, uint32_t fileId, QString path,
                               const QByteArray& offerId = QByteArray(), bool placeChosen = false);
    /**
     * KHANDAQ (0.2.57): accepts an offer of a file partly here (Air::fileResume): toxcore seeks to
     * offset before the accept, and what comes is appended to path from there. path is the part
     * it left (or, from an older build, the file under its own name), or a free part beside it
     * (Air::freePartPath) for one that starts again. offerId as for acceptFileRecvRequest.
     * KHANDAQ (15.12.2026): placeChosen, the person chose that place before (ToxFile::placeChosen).
     */
    void resumeFileRecv(uint32_t friendId, uint32_t fileId, QString path, uint64_t offset,
                        const QByteArray& offerId = QByteArray(), bool placeChosen = false);
    /**
     * KHANDAQ (0.2.57): accepts an offer of a file that is all here already from offset, its last
     * byte, so both sides end; nothing is written and nothing is signalled for it. offerId as for
     * acceptFileRecvRequest.
     */
    void finishFileRecvQuietly(uint32_t friendId, uint32_t fileId, uint64_t offset,
                               const QByteArray& offerId = QByteArray());
    /**
     * KHANDAQ (0.2.57): an offer of a file the person cancelled or declined before
     * (Air::FileResume::Step::AskAgain) stays theirs to answer, also once its sender went offline
     * and offers it again (ToxFile::refusedHere). By its Tox file id: it may wait for its sender
     * under a number of its own already.
     */
    void markFileRecvRefused(uint32_t friendId, const QByteArray& resumeFileId);
    /**
     * KHANDAQ (inbox #106, task 14, docs/LARGE-FILES.md section 10): Download again on a file of
     * the person that stopped, was declined or was cancelled here. Its sender is asked to offer it
     * again (packet 164) while they are online, at once or once they are back; the offer of it that
     * comes is taken (takeAskedAgain). No offer within reofferWaitMs of the ask is said once
     * (fileNotOfferedAgain); a later one is still taken.
     */
    void askFileAgain(uint32_t friendId, const QByteArray& fileId);
    /** KHANDAQ (inbox #106): whether the person's offer of fileId was asked for; the ask ends. */
    bool takeAskedAgain(uint32_t friendId, const QByteArray& fileId);
    /** KHANDAQ (inbox #106): whether our file of this Tox file id goes to the person, or waits. */
    bool sendsFile(uint32_t friendId, const QByteArray& fileId) const;

    unsigned corefileIterationInterval();
    /**
     * KHANDAQ (task 15): a file (not an avatar) is moving, to or from a friend who is online, as the
     * core loop last saw it; any thread. An update waits for it to end.
     */
    bool transferring() const;
    /**
     * KHANDAQ (0.2.57): the friend was removed, and toxcore forgot their transfers without a word
     * (m_delfriend). Nothing of theirs is kept, waiting or not: a friend added later can get their
     * number, and none of it is offered to that friend or taken for one of theirs.
     */
    void forgetFriend(uint32_t friendId);
    /**
     * KHANDAQ (0.2.57): called by the core loop after tox_iterate, with its lock held. Offers again
     * our files that waited for a friend who is back, and ends as stopped those of a friend who is
     * back and offered nothing again for a while: an older client that cannot go on.
     */
    void process(qint64 nowMs);

    /**
     * KHANDAQ (0.2.57): how long after a friend is back our files that waited are offered to them
     * again. 0.2.56 and older qTox, on the status every connection brings, mark each file of that
     * friend as going and forget it, on their GUI thread a moment after the status came: an offer
     * that reached them first was taken so, showed no Accept and never went on.
     */
    static constexpr qint64 offerAgainAfterMs = 2000;

signals:
    /**
     * KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md): a file of ours to a friend whose link went waits for them (keepForFriend);
     * the window may wake their phone once.
     */
    void fileSendCut(ToxFile file);
    void fileSendStarted(ToxFile file);
    void fileReceiveRequested(ToxFile file);
    void fileTransferAccepted(ToxFile file);
    void fileTransferCancelled(ToxFile file);
    void fileTransferFinished(ToxFile file);
    void fileTransferPaused(ToxFile file);
    void fileTransferInfo(ToxFile file);
    void fileTransferRemotePausedUnpaused(ToxFile file, bool paused);
    void fileTransferBrokenUnbroken(ToxFile file, bool broken);
    void fileSendFailed(uint32_t friendId, const QString& fname);
    /**
     * KHANDAQ (task 14, docs/LARGE-FILES.md section 2): the person offered a file over the cap,
     * which was refused at its offer; it makes no entry.
     */
    void fileOverLimit(uint32_t friendId, qint64 bytes);
    /** KHANDAQ (task 14, section 8): an earlier Khandaq of the person refused our file for its size. */
    void fileOverTheirLimit(uint32_t friendId);
    /**
     * KHANDAQ (task 14, section 2): a file of the person finds no room where it goes: it needs
     * neededBytes, freeBytes are free. One not yet accepted still waits for Accept.
     */
    void fileNoRoom(uint32_t friendId, const QString& fileName, qint64 neededBytes, qint64 freeBytes);
    /** KHANDAQ (task 14, section 5): writing a file of the person failed with room to spare. */
    void fileWriteFailed(uint32_t friendId);
    /** KHANDAQ (inbox #106, section 10): the person asks for our file of this Tox file id again. */
    void fileAskedAgain(uint32_t friendId, const QByteArray& fileId);
    /** KHANDAQ (inbox #106, section 10): no offer answered an ask of ours to the person in time. */
    void fileNotOfferedAgain(uint32_t friendId);

private:
    CoreFile(Tox* core_, CompatibleRecursiveMutex& coreLoopLock_);
    /** Sends what goes before an offer of this file made at offeredMs, under the core loop's lock. */
    void sendBeforeOffer(uint32_t friendId, const QByteArray& fileId, qint64 offeredMs);

    BeforeOffer beforeOffer;

    ToxFile* findFile(uint32_t friendId, uint32_t fileId);
    void addFile(uint32_t friendId, uint32_t fileId, const ToxFile& file);
    void removeFile(uint32_t friendId, uint32_t fileId);
    /** The transfers of a friend who went offline wait for them, under numbers of their own. */
    void keepForFriend(uint32_t friendId);
    /** backMs: when the friend came back (monotonic ms), from which theirs wait for an offer. */
    void offerAgain(uint32_t friendId, qint64 backMs);
    /** An offer that goes on with a file that waits for its sender; false when none waits. */
    bool takeWaitingFile(const ToxFile& offer);
    /** What came of startReceiving. */
    enum class Receiving
    {
        /** It goes on from the offset, or waits paused here. */
        Started,
        /** toxcore is still at the start, as the offer came, and nothing here was touched. */
        Offered,
        /** toxcore went to the offset, but nothing can be written there: stopReceiving ends it. */
        Failed,
    };
    /** Seeks to offset, opens the file there and accepts the offer, unless it is paused here. */
    Receiving startReceiving(ToxFile& file, uint64_t offset);
    /**
     * Ends an offer toxcore went on with where this side cannot: declined there, so its sender
     * knows, and stopped here, with what came of it as it was.
     */
    void stopReceiving(uint32_t friendId, uint32_t fileId);
    /** Ends an incoming file that waited for its sender as stopped, keeping what came of it. */
    void endWaitingFile(uint64_t key);
    /** KHANDAQ (0.2.57): whether a transfer other than the one under key has path as its file. */
    bool otherFileAt(const QString& path, uint64_t key) const;
    /** KHANDAQ (0.2.57): a file that came whole leaves its part for the name it came for. */
    void giveWholeName(ToxFile& file);
    /** KHANDAQ (0.2.57): the part of a file of the person that will not come any more goes. */
    void dropPart(ToxFile& file);
    /**
     * KHANDAQ (task 14): whether there is room at path for what is left of a file of the person
     * from offset; fileNoRoom says so when there is not.
     */
    bool hasRoomFor(const ToxFile& file, const QString& path, uint64_t offset);
    /**
     * KHANDAQ (task 14): the bytes of a file of the person written to its part, or flushed at its
     * end (data empty). A write that fails, as on a full disk, ends the transfer on both sides,
     * its part going (it may lack what the buffer held), and says why; false then.
     */
    bool writeReceived(ToxFile& file, const char* data, qint64 length);
    /**
     * KHANDAQ (28.11.2026): the reply a file of ours goes as (packet 191, Air::FileReply), right
     * after toxcore took its offer: lossless packets keep their order behind the offer, so the
     * friend has the entry of the file when it comes. Nothing for a file sent as no reply.
     */
    void sendFileReply(uint32_t friendId, const ToxFile& file);
    static constexpr uint64_t getFriendKey(uint32_t friendId, uint32_t fileId)
    {
        return (static_cast<std::uint64_t>(friendId) << 32) + fileId;
    }

    static void connectCallbacks(Tox& tox);
    static void onFileReceiveCallback(Tox* tox, uint32_t friendId, uint32_t fileId, uint32_t kind,
                                      uint64_t filesize, const uint8_t* fname, size_t fnameLen,
                                      void* vCore);
    static void onFileControlCallback(Tox* tox, uint32_t friendId, uint32_t fileId,
                                      Tox_File_Control control, void* vCore);
    static void onFileDataCallback(Tox* tox, uint32_t friendId, uint32_t fileId, uint64_t pos,
                                   size_t length, void* vCore);
    static void onFileRecvChunkCallback(Tox* tox, uint32_t friendId, uint32_t fileId, uint64_t position,
                                        const uint8_t* data, size_t length, void* vCore);

    static QString getCleanFileName(QString filename);

public:
    /**
     * KHANDAQ (names, 30.11.2026): the name of a file a person sends, as every view shows it and the
     * disk takes it: display-safe (Names::sanitizeDisplayText), and on Windows without the
     * characters its file names refuse.
     */
    static QString incomingFileName(const QByteArray& raw);

private:

private slots:
    /** Called on the core thread, in tox_iterate (Qt::DirectConnection). */
    void onFriendLinkChanged(uint32_t friendId, int toxConnection);

private:
    QHash<uint64_t, ToxFile> fileMap;
    /**
     * Friends back online, whose files that waited process() offers again offerAgainAfterMs later:
     * when they came back (monotonic ms), or -1 until process() has seen them.
     */
    QHash<uint32_t, qint64> friendsBack;
    /**
     * KHANDAQ (inbox #106, task 14): the files of the people asked for again, by friend number;
     * process sends each ask while its person is online. Under coreLoopLock.
     */
    QHash<uint32_t, Air::LargeFiles::ReofferAsks> askedAgain;
    /**
     * Incoming files that wait for their sender, by key: when the sender came back (monotonic ms),
     * or -1 while they are offline.
     */
    QHash<uint64_t, qint64> waitingSince;
    /** Incoming files that are all here already: their last byte comes once more, unseen. */
    QSet<uint64_t> quietFiles;
    /** Numbers for files that wait, which toxcore never gives (it gives below 1 << 24). */
    uint32_t nextWaitingNumber = 0;
    Tox* tox;
    CompatibleRecursiveMutex* coreLoopLock = nullptr;
    /** What corefileIterationInterval saw, for transferring(). */
    std::atomic<bool> movingFiles{false};
};
