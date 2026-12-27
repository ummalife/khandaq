/*
    Copyright © 2019 by The qTox Project Contributors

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

#include "src/core/toxfilepause.h"
#include "src/core/toxfileprogress.h"

#include <QDateTime>
#include <QString>
#include <memory>
#include <QCryptographicHash>

class QFile;
class QTimer;

struct ToxFile
{
    // Note do not change values, these are directly inserted into the DB in their
    // current form, changing order would mess up database state!
    enum FileStatus
    {
        INITIALIZING = 0,
        PAUSED = 1,
        TRANSMITTING = 2,
        BROKEN = 3,
        CANCELED = 4,
        FINISHED = 5,
    };

    // Note do not change values, these are directly inserted into the DB in their
    // current form (can add fields though as db representation is an int)
    enum FileDirection : bool
    {
        SENDING = 0,
        RECEIVING = 1,
    };

    /**
     * KHANDAQ (0.2.57): what tells the file a file of the person goes to from another one at its
     * path (Air::isOwnPart), before anything of it goes on there. -1 where it is not known.
     */
    struct Stamp
    {
        /** When the file was made (its birth time), in ms since the epoch. */
        qint64 bornMs = -1;
        /** Its length and its last change, in ms since the epoch, when its transfer was cut. */
        qint64 bytes = -1;
        qint64 modifiedMs = -1;

        bool operator==(const Stamp& other) const
        {
            return bornMs == other.bornMs && bytes == other.bytes
                   && modifiedMs == other.modifiedMs;
        }
        bool operator!=(const Stamp& other) const
        {
            return !(*this == other);
        }
    };

    ToxFile();
    ToxFile(uint32_t fileNum_, uint32_t friendId_, QString fileName_, QString filePath_,
            uint64_t filesize, FileDirection direction);

    bool operator==(const ToxFile& other) const;
    bool operator!=(const ToxFile& other) const;

    void setFilePath(QString path);
    bool open(bool write);
    /**
     * Opens the file to receive into from offset on: what is there before it stays and anything
     * after it goes. At 0 it is open(true).
     */
    bool openAt(uint64_t offset);

    uint8_t fileKind;
    uint32_t fileNum;
    uint32_t friendId;
    QString fileName;
    QString filePath;
    std::shared_ptr<QFile> file;
    FileStatus status;
    FileDirection direction;
    QByteArray avatarData;
    QByteArray resumeFileId;
    std::shared_ptr<QCryptographicHash> hashGenerator = std::make_shared<QCryptographicHash>(QCryptographicHash::Sha256);
    ToxFilePause pauseStatus;
    ToxFileProgress progress;
    /**
     * KHANDAQ (0.2.57): the friend went offline in the middle of it. toxcore has forgotten it then,
     * but it stays where it was, waiting for them; it goes on by itself when they are back.
     */
    bool connectionLost = false;
    /**
     * KHANDAQ (0.2.57): an offer of a file that already has its entry in the chat (the same Tox
     * file id): it goes on in that entry instead of making a new one.
     */
    bool continued = false;
    /**
     * KHANDAQ (0.2.57): the person cancelled or declined this file of theirs here, or the history
     * keeps it as cancelled (it does not say who stopped it). An offer of it again waits in its
     * entry for the person, never coming by itself, until they accept it.
     */
    bool refusedHere = false;
    /**
     * KHANDAQ (inbox #36): its sender cancelled this file of theirs before it was whole here
     * (their CANCEL), so its entry says so instead of "The download stopped". For this run of the
     * app only: the history keeps no word of who stopped a file; an offer of it again is a new
     * ToxFile, without it.
     */
    bool cancelledThere = false;
    /**
     * KHANDAQ (task 31, the audit of MSG-34, D3): of theirs, the person chose where it goes
     * (Save as), so it is theirs wherever they put it: at the end of its message the app takes it
     * from nowhere (the owner, 13.12.2026: only a file the app left as it left it goes).
     * KHANDAQ (15.12.2026): an interrupted one keeps it in its row (History::setFileUnderway), also
     * across a start, and an offer of it again goes on with it (Air::OfferPlan::goOnPlaceChosen).
     */
    bool placeChosen = false;
    /**
     * KHANDAQ (MED-20, docs/LARGE-FILES.md section 11.2): of a member, read from the history as
     * interrupted: it was under way when the app was closed, and nothing of it was kept across the
     * start (ChatHistory::onFileUpdated marks a file of a group under way so in its row).
     */
    bool stoppedAtClose = false;
    /**
     * KHANDAQ (0.2.57): a file of a group that a member relayed (history sync) instead of its
     * sender: toxcore vouches for nobody, so the key its entry names is what that member says. It
     * is never taken for ours, and a Report on it names no author.
     */
    bool relayed = false;
    /**
     * KHANDAQ (05.12.2026, K-01): of a relayed file, the member who relayed it is not the author it
     * names (Air::relayProvesAuthor): its entry says "Author not confirmed", as a relayed text's
     * does and as on iOS; the history keeps it so (History::addNewFileMessage). A file that only
     * its author relayed names them.
     */
    bool authorUnconfirmed = false;
    /**
     * KHANDAQ (inbox #137, 04.12.2026): of a relayed file (the history sync, the history for new
     * members), the time on its row, as the member who relayed it gives it; invalid for any other.
     * Its entry and its row in the history stand at that time (entryTime), among the texts of
     * then, as on Android and iOS.
     */
    QDateTime relayedTime;
    /**
     * KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): of a file of a group, when it was sent, as
     * its packets say: of ours, when we sent it, the time of its entry and its row; of a member's
     * that came live, when its first packet says, never later than it came, which its entry shows
     * (shownTime) while it stands at when it came. Invalid for none, and for every other file.
     */
    QDateTime sentTime;
    /**
     * KHANDAQ (27.12.2026): the time a new entry of a file takes when it is not relayed and not
     * ours with a sentTime: the next stamp of its chat (ChatHistory::onFileUpdated), as a text
     * takes it, after every entry made before it, where now could stand before texts dated ahead
     * of the clock. Invalid until then.
     */
    QDateTime enteredTime;
    /**
     * The time a new entry of the file and its row in the history take: relayedTime, of ours its
     * sentTime, else enteredTime, or now.
     */
    QDateTime entryTime() const;
    /** KHANDAQ (0.2.57): of a file of the person, what tells the file it goes to (Stamp). */
    Stamp stamp;
    /**
     * KHANDAQ (task 14): of ours, when toxcore last took its offer, in ms since the epoch; -1
     * before. A cancel within 10 s of it, before a byte, is an earlier Android refusing its size
     * (Air::LargeFiles::cancelledByTheirLimit).
     */
    qint64 offeredAtMs = -1;
    /**
     * KHANDAQ (inbox #106, task 14): a file of a member of Khandaq Community that is here already,
     * held until Show. For this run only: the history keeps no word of it, and an entry of it read
     * again from there waits for Accept, which fetches it. KHANDAQ (X-5): nothing holds such a
     * file since 10.12.2026 (docs/LARGE-FILES.md section 2), so nothing sets this.
     */
    bool held = false;
    /**
     * KHANDAQ (inbox #106, task 14, docs/LARGE-FILES.md section 10): ours, and the person here
     * cancelled it (not its receiver): an ask for it again is not answered
     * (Widget::onFileAskedAgain).
     */
    bool cancelledHere = false;
    /**
     * KHANDAQ (28.11.2026): the head of the reply the file was sent as (Air::FileReply), which its
     * entry draws as a quote over it; empty for a file sent as no reply. Ours carries it from the
     * send on and goes with it each time the file is offered (packet 191); one of the person or of a
     * member takes it when their 191 or 0x45 comes. The history row keeps no place for it: the
     * entry store keeps it (Air::EntryMarksStore::fileReply).
     */
    QString replyHeader;
};
