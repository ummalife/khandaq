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

#include <QtTest/QtTest>

#include <algorithm>

using Air::Attachment;
using Air::AttachmentKind;
using Air::AttachmentList;
using Air::AttachmentPlace;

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

/** A conversation as the log gives its files, which counts how often it is asked. */
struct Conversation
{
    QVector<Attachment> all;
    int asked = 0;

    AttachmentList::Read reader()
    {
        return [this](const AttachmentPlace& place, int count) {
            ++asked;
            QVector<Attachment> page;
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
        list.loadMore(AttachmentKind::File, 50);
    }
    QCOMPARE(list.of(AttachmentKind::File).size(), count);
    for (int i = 0; i < count; ++i) {
        QCOMPARE(list.of(AttachmentKind::File).at(i).order, qint64(count - 1 - i));
    }
    QVERIFY(list.of(AttachmentKind::Audio).isEmpty());
    QVERIFY(list.of(AttachmentKind::Voice).isEmpty());
}

/** @brief A page reads on only for what is asked for; another folder keeps what it brought. */
void TestAirAttachments::aFolderIsFilledNoFurtherThanAsked()
{
    Conversation conversation;
    for (int i = 0; i < AttachmentList::pageSize * 4; ++i) {
        conversation.all.append(
            attachmentNamed(i, i % 2 == 0 ? QStringLiteral("a.pdf") : QStringLiteral("a.mp3")));
    }
    AttachmentList list(conversation.reader());
    list.loadMore(AttachmentKind::File, 10);
    QCOMPARE(conversation.asked, 1);
    QCOMPARE(list.of(AttachmentKind::File).size(), AttachmentList::pageSize / 2);
    QCOMPARE(list.of(AttachmentKind::Audio).size(), AttachmentList::pageSize / 2);
    QVERIFY(!list.atEnd());
    list.loadMore(AttachmentKind::Audio, 10);
    QCOMPARE(conversation.asked, 2);
    QCOMPARE(list.of(AttachmentKind::File).size(), AttachmentList::pageSize);
}

void TestAirAttachments::aFolderOfFewIsLookedForSomePagesAtATime()
{
    Conversation conversation;
    conversation.all.append(attachmentNamed(0, QStringLiteral("voice.file.m4a")));
    for (int i = 1; i < AttachmentList::pageSize * (AttachmentList::pagesAtOnce + 1); ++i) {
        conversation.all.append(attachmentNamed(i, QStringLiteral("photo.jpg")));
    }
    AttachmentList list(conversation.reader());
    list.loadMore(AttachmentKind::Voice, 1);
    QCOMPARE(conversation.asked, AttachmentList::pagesAtOnce);
    QVERIFY(list.of(AttachmentKind::Voice).isEmpty());
    QVERIFY(!list.atEnd());
    list.loadMore(AttachmentKind::Voice, 1);
    QCOMPARE(list.of(AttachmentKind::Voice).size(), 1);
}

void TestAirAttachments::aFileThatComesMeanwhileIsShownAfterAReload()
{
    Conversation conversation;
    for (int i = 0; i < AttachmentList::pageSize + 1; ++i) {
        conversation.all.append(attachmentNamed(i, QStringLiteral("a.pdf")));
    }
    AttachmentList list(conversation.reader());
    list.loadMore(AttachmentKind::File, 1);
    conversation.all.append(attachmentNamed(1000, QStringLiteral("new.pdf")));
    list.loadMore(AttachmentKind::File, AttachmentList::pageSize);
    QVERIFY(list.atEnd());
    QCOMPARE(list.of(AttachmentKind::File).size(), AttachmentList::pageSize + 1);
    QCOMPARE(list.of(AttachmentKind::File).last().order, qint64(0));

    list.reload();
    QVERIFY(!list.atEnd());
    QVERIFY(list.of(AttachmentKind::File).isEmpty());
    list.loadMore(AttachmentKind::File, 1);
    QCOMPARE(list.of(AttachmentKind::File).first().name, QStringLiteral("new.pdf"));
}

void TestAirAttachments::aConversationWithoutFilesEnds()
{
    Conversation conversation;
    AttachmentList list(conversation.reader());
    list.loadMore(AttachmentKind::File, 10);
    QVERIFY(list.atEnd());
    list.loadMore(AttachmentKind::File, 10);
    QCOMPARE(conversation.asked, 1);
}

QTEST_GUILESS_MAIN(TestAirAttachments)
#include "airattachments_test.moc"
