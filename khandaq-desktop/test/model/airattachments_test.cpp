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

// KHANDAQ (parity MSG-14): the folders of the files of a conversation, and their pages.

#include "src/core/toxfile.h"
#include "src/model/air/airattachments.h"
#include "src/model/air/airvideomessage.h"

#include <QtTest/QtTest>

#include <algorithm>

using Air::Attachment;
using Air::AttachmentKind;
using Air::AttachmentList;
using Air::AttachmentPlace;
using Air::ChatGallery::Tab;
using Air::ChatGallery::Transfer;

Q_DECLARE_METATYPE(AttachmentKind)

namespace {
Attachment attachmentNamed(qint64 order, const QString& name)
{
    Attachment attachment;
    attachment.order = order;
    attachment.timeMs = order * 1000;
    attachment.name = name;
    return attachment;
}

/**
 * A conversation as the log gives its files, which counts how often it is asked; while broken, its
 * store cannot be read.
 */
struct Conversation
{
    QVector<Attachment> all;
    int asked = 0;
    bool broken = false;

    AttachmentList::Read reader()
    {
        return [this](const AttachmentPlace& place, int count, bool* failed) {
            ++asked;
            QVector<Attachment> page;
            if (broken) {
                if (failed) {
                    *failed = true;
                }
                return page;
            }
            for (int i = all.size() - 1; i >= 0 && page.size() < count; --i) {
                if (Air::standsBefore(all.at(i), place, false)) {
                    page.append(all.at(i));
                }
            }
            return page;
        };
    }
};
} // namespace

class TestAirAttachments : public QObject
{
    Q_OBJECT
private slots:
    void aFileStandsInOneFolder_data();
    void aFileStandsInOneFolder();
    void onlyAFileThatIsHereHasAPath();
    void theOrderIsTheTranscripts();
    void everyFileComesOnceNewestFirst();
    void aFolderIsFilledNoFurtherThanAsked();
    void aFolderOfFewIsLookedForSomePagesAtATime();
    void aFileThatComesMeanwhileIsShownAfterAReload();
    void aConversationWithoutFilesEnds();
    void aFileStandsInTheTabOfTheGallery();
    void theTransferIsWhatItsEntrySays();
    void aReadThatFailsStopsTheReadsUntilAReload();
    void everyTabIsReadAsFarAsTheRowsAsked();
};

void TestAirAttachments::aFileStandsInOneFolder_data()
{
    QTest::addColumn<QString>("name");
    QTest::addColumn<AttachmentKind>("kind");

    const auto add = [](const char* name, AttachmentKind kind) {
        QTest::newRow(name) << QString::fromUtf8(name) << kind;
    };
    // A voice note ends as an audio file does.
    add("voice_3F9A.file.m4a", AttachmentKind::Voice);
    add("VOICE.FILE.M4A", AttachmentKind::Voice);
    add("song.m4a", AttachmentKind::Audio);
    add("Song.MP3", AttachmentKind::Audio);
    add("сура.opus", AttachmentKind::Audio);
    add("take.2.flac", AttachmentKind::Audio);
    add("notes.pdf", AttachmentKind::File);
    add("photo.jpg", AttachmentKind::File);
    add("video.mp4", AttachmentKind::File);
    add("song.mp3.zip", AttachmentKind::File);
    add("mp3", AttachmentKind::File);
    add(".mp3", AttachmentKind::File);
    add("name.", AttachmentKind::File);
}

void TestAirAttachments::aFileStandsInOneFolder()
{
    QFETCH(QString, name);
    QFETCH(AttachmentKind, kind);
    QCOMPARE(Air::attachmentKind(name), kind);
}

/**
 * @brief Of ours the path is where we took it from, whatever became of sending it; of theirs only
 * once all of it came: a part on the way opens as nothing.
 */
void TestAirAttachments::onlyAFileThatIsHereHasAPath()
{
    const QString path = QStringLiteral("/files/notes.pdf");
    ToxFile theirs(0, 0, QStringLiteral("notes.pdf"), path, 5000, ToxFile::RECEIVING);
    for (const ToxFile::FileStatus status :
         {ToxFile::INITIALIZING, ToxFile::PAUSED, ToxFile::TRANSMITTING, ToxFile::BROKEN,
          ToxFile::CANCELED}) {
        theirs.status = status;
        QVERIFY(Air::attachmentOf(1, 2, QStringLiteral("key"), theirs).path.isEmpty());
    }
    theirs.status = ToxFile::FINISHED;
    const Attachment whole = Air::attachmentOf(1, 2, QStringLiteral("key"), theirs);
    QCOMPARE(whole.path, path);
    QCOMPARE(whole.name, QStringLiteral("notes.pdf"));
    QCOMPARE(whole.size, qint64(5000));
    QCOMPARE(whole.order, qint64(1));
    QCOMPARE(whole.timeMs, qint64(2));
    QCOMPARE(whole.author, QStringLiteral("key"));
    QVERIFY(!whole.ours);

    ToxFile ours(0, 0, QStringLiteral("notes.pdf"), path, 5000, ToxFile::SENDING);
    ours.status = ToxFile::CANCELED;
    const Attachment sent = Air::attachmentOf(1, 2, QStringLiteral("key"), ours);
    QCOMPARE(sent.path, path);
    QVERIFY(sent.ours);
}

/**
 * @brief A group stands its files by their time, then by how they came; any other conversation by
 * how they came alone. Nothing stands before itself, and everything before the first place.
 */
void TestAirAttachments::theOrderIsTheTranscripts()
{
    Attachment early = attachmentNamed(2, QStringLiteral("early"));
    Attachment late = attachmentNamed(1, QStringLiteral("late"));
    early.timeMs = 1000;
    late.timeMs = 2000;
    QVERIFY(Air::standsBefore(early, AttachmentPlace(late), true));
    QVERIFY(!Air::standsBefore(late, AttachmentPlace(early), true));
    QVERIFY(Air::standsBefore(late, AttachmentPlace(early), false));
    QVERIFY(!Air::standsBefore(early, AttachmentPlace(late), false));

    late.timeMs = early.timeMs;
    QVERIFY(Air::standsBefore(late, AttachmentPlace(early), true));
    QVERIFY(!Air::standsBefore(early, AttachmentPlace(late), true));
    for (const bool byTime : {false, true}) {
        QVERIFY(!Air::standsBefore(early, AttachmentPlace(early), byTime));
        QVERIFY(Air::standsBefore(early, AttachmentPlace(), byTime));
    }
}

void TestAirAttachments::everyFileComesOnceNewestFirst()
{
    Conversation conversation;
    const int count = AttachmentList::pageSize * 3 + 1;
    for (int i = 0; i < count; ++i) {
        conversation.all.append(attachmentNamed(i, QStringLiteral("%1.pdf").arg(i)));
    }
    AttachmentList list(conversation.reader());
    while (!list.atEnd()) {
        list.loadMore(Tab::Files, 50);
    }
    QCOMPARE(list.of(Tab::Files).size(), count);
    for (int i = 0; i < count; ++i) {
        QCOMPARE(list.of(Tab::Files).at(i).order, qint64(count - 1 - i));
    }
    QVERIFY(list.of(Tab::Media).isEmpty());
    QVERIFY(list.of(Tab::Voice).isEmpty());
}

/** @brief A page reads on only for what is asked for; another tab keeps what it brought. */
void TestAirAttachments::aFolderIsFilledNoFurtherThanAsked()
{
    Conversation conversation;
    for (int i = 0; i < AttachmentList::pageSize * 4; ++i) {
        conversation.all.append(
            attachmentNamed(i, i % 2 == 0 ? QStringLiteral("a.pdf") : QStringLiteral("a.mp4")));
    }
    AttachmentList list(conversation.reader());
    list.loadMore(Tab::Files, 10);
    QCOMPARE(conversation.asked, 1);
    QCOMPARE(list.of(Tab::Files).size(), AttachmentList::pageSize / 2);
    QCOMPARE(list.of(Tab::Media).size(), AttachmentList::pageSize / 2);
    QVERIFY(!list.atEnd());
    list.loadMore(Tab::Media, 10);
    QCOMPARE(conversation.asked, 2);
    QCOMPARE(list.of(Tab::Files).size(), AttachmentList::pageSize);
}

void TestAirAttachments::aFolderOfFewIsLookedForSomePagesAtATime()
{
    Conversation conversation;
    conversation.all.append(attachmentNamed(0, QStringLiteral("voice.file.m4a")));
    for (int i = 1; i < AttachmentList::pageSize * (AttachmentList::pagesAtOnce + 1); ++i) {
        conversation.all.append(attachmentNamed(i, QStringLiteral("clip.mp4")));
    }
    AttachmentList list(conversation.reader());
    list.loadMore(Tab::Voice, 1);
    QCOMPARE(conversation.asked, AttachmentList::pagesAtOnce);
    QVERIFY(list.of(Tab::Voice).isEmpty());
    QVERIFY(!list.atEnd());
    list.loadMore(Tab::Voice, 1);
    QCOMPARE(list.of(Tab::Voice).size(), 1);
}

void TestAirAttachments::aFileThatComesMeanwhileIsShownAfterAReload()
{
    Conversation conversation;
    for (int i = 0; i < AttachmentList::pageSize + 1; ++i) {
        conversation.all.append(attachmentNamed(i, QStringLiteral("a.pdf")));
    }
    AttachmentList list(conversation.reader());
    list.loadMore(Tab::Files, 1);
    conversation.all.append(attachmentNamed(1000, QStringLiteral("new.pdf")));
    list.loadMore(Tab::Files, AttachmentList::pageSize);
    QVERIFY(list.atEnd());
    QCOMPARE(list.of(Tab::Files).size(), AttachmentList::pageSize + 1);
    QCOMPARE(list.of(Tab::Files).last().order, qint64(0));

    list.reload();
    QVERIFY(!list.atEnd());
    QVERIFY(list.of(Tab::Files).isEmpty());
    list.loadMore(Tab::Files, 1);
    QCOMPARE(list.of(Tab::Files).first().name, QStringLiteral("new.pdf"));
}

void TestAirAttachments::aConversationWithoutFilesEnds()
{
    Conversation conversation;
    AttachmentList list(conversation.reader());
    list.loadMore(Tab::Files, 10);
    QVERIFY(list.atEnd());
    list.loadMore(Tab::Files, 10);
    QCOMPARE(conversation.asked, 1);
}

/**
 * KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 3): a video in Photos and videos, a voice message
 * and a circle in Voice messages, anything else, audio among it, in Files.
 */
void TestAirAttachments::aFileStandsInTheTabOfTheGallery()
{
    const QByteArray circleId = Air::VideoMessage::writeTag(12000, 480, QByteArray(20, '\x5a'));
    QVERIFY(!circleId.isEmpty());
    Attachment circle = attachmentNamed(5, QStringLiteral("circle_0a1b2c3d.mp4"));
    circle.size = 4000;
    circle.fileId = circleId;
    Conversation conversation;
    conversation.all = {attachmentNamed(1, QStringLiteral("plan.pdf")),
                        attachmentNamed(2, QStringLiteral("clip.mp4")),
                        attachmentNamed(3, QStringLiteral("voice_0a1b2c3d.file.m4a")),
                        attachmentNamed(4, QStringLiteral("song.mp3")), circle};
    AttachmentList list(conversation.reader());
    list.loadMore(Tab::Media, 1);
    QVERIFY(list.atEnd());
    const auto namesOf = [&list](Tab tab) {
        QStringList names;
        for (const Attachment& file : list.of(tab)) {
            names << file.name;
        }
        return names;
    };
    QCOMPARE(namesOf(Tab::Media), QStringList{QStringLiteral("clip.mp4")});
    QCOMPARE(namesOf(Tab::Files),
             (QStringList{QStringLiteral("song.mp3"), QStringLiteral("plan.pdf")}));
    QCOMPARE(namesOf(Tab::Voice), (QStringList{QStringLiteral("circle_0a1b2c3d.mp4"),
                                               QStringLiteral("voice_0a1b2c3d.file.m4a")}));
    QCOMPARE(Air::galleryTabOf(circle), Tab::Voice);
}

/**
 * KHANDAQ (MED-29, section 5): a file of theirs is offered, on its way, waiting for the connection,
 * stopped or declined here, as its entry says; ours is here. The id, the bytes that came and a hold
 * of Khandaq Community go with it.
 */
void TestAirAttachments::theTransferIsWhatItsEntrySays()
{
    ToxFile theirs(0, 0, QStringLiteral("clip.mp4"), QString(), 5000, ToxFile::RECEIVING);
    theirs.resumeFileId = QByteArray(32, '\x07');
    const auto transferOf = [&theirs](ToxFile::FileStatus status) {
        theirs.status = status;
        return Air::attachmentOf(1, 2, QStringLiteral("key"), theirs).transfer;
    };
    QCOMPARE(transferOf(ToxFile::FINISHED), Transfer::Done);
    QCOMPARE(transferOf(ToxFile::INITIALIZING), Transfer::Offered);
    QCOMPARE(transferOf(ToxFile::TRANSMITTING), Transfer::Moving);
    QCOMPARE(transferOf(ToxFile::PAUSED), Transfer::Moving);
    theirs.connectionLost = true;
    QCOMPARE(transferOf(ToxFile::PAUSED), Transfer::WaitsConnection);
    QCOMPARE(transferOf(ToxFile::BROKEN), Transfer::Stopped);
    QCOMPARE(transferOf(ToxFile::CANCELED), Transfer::Stopped);
    theirs.refusedHere = true;
    QCOMPARE(transferOf(ToxFile::CANCELED), Transfer::Declined);

    theirs.status = ToxFile::TRANSMITTING;
    QVERIFY(theirs.progress.addSample(1200));
    theirs.held = true;
    const Attachment coming =
        Air::attachmentOf(1, 2, QStringLiteral("key"), theirs, QStringLiteral("member"));
    QCOMPARE(coming.fileId, QByteArray(32, '\x07'));
    QCOMPARE(coming.moved, qint64(1200));
    QVERIFY(coming.held);
    QCOMPARE(coming.authorName, QStringLiteral("member"));

    ToxFile ours(0, 0, QStringLiteral("clip.mp4"), QStringLiteral("/files/clip.mp4"), 5000,
                 ToxFile::SENDING);
    for (const ToxFile::FileStatus status :
         {ToxFile::INITIALIZING, ToxFile::PAUSED, ToxFile::TRANSMITTING, ToxFile::BROKEN,
          ToxFile::CANCELED, ToxFile::FINISHED}) {
        ours.status = status;
        QCOMPARE(Air::attachmentOf(1, 2, QStringLiteral("key"), ours).transfer, Transfer::Done);
    }
}

/**
 * KHANDAQ (MED-29, section 3): a read the store refuses leaves the tabs empty and failed, reads
 * nothing more until a reload, and a reload reads again.
 */
void TestAirAttachments::aReadThatFailsStopsTheReadsUntilAReload()
{
    Conversation conversation;
    conversation.all = {attachmentNamed(1, QStringLiteral("plan.pdf"))};
    conversation.broken = true;
    AttachmentList list(conversation.reader());
    list.loadMore(Tab::Files, 10);
    QCOMPARE(conversation.asked, 1);
    QVERIFY(list.failed());
    QVERIFY(!list.atEnd());
    QVERIFY(list.of(Tab::Files).isEmpty());
    list.loadMore(Tab::Files, 10);
    list.readAsFarAs(10);
    QCOMPARE(conversation.asked, 1);

    conversation.broken = false;
    list.reload();
    QVERIFY(!list.failed());
    list.loadMore(Tab::Files, 10);
    QCOMPARE(list.of(Tab::Files).size(), 1);
    QVERIFY(list.atEnd());
}

/**
 * KHANDAQ (MED-29, section 2): what was read, of every tab, can be read again as far after a
 * change: whole pages, until the rows asked, the end or a failure.
 */
void TestAirAttachments::everyTabIsReadAsFarAsTheRowsAsked()
{
    Conversation conversation;
    for (int i = 0; i < AttachmentList::pageSize * 3 - 10; ++i) {
        conversation.all.append(
            attachmentNamed(i, i % 3 == 0 ? QStringLiteral("a.pdf") : QStringLiteral("a.mp4")));
    }
    AttachmentList list(conversation.reader());
    list.readAsFarAs(AttachmentList::pageSize + 1);
    QCOMPARE(conversation.asked, 2);
    QCOMPARE(list.rowsRead(), 2 * AttachmentList::pageSize);
    QCOMPARE(list.of(Tab::Files).size() + list.of(Tab::Media).size(), list.rowsRead());
    list.readAsFarAs(AttachmentList::pageSize);
    QCOMPARE(conversation.asked, 2);
    list.readAsFarAs(AttachmentList::pageSize * 10);
    QVERIFY(list.atEnd());
    QCOMPARE(list.rowsRead(), conversation.all.size());
    QCOMPARE(conversation.asked, 3);
}

QTEST_GUILESS_MAIN(TestAirAttachments)
#include "airattachments_test.moc"
