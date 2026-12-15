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

// KHANDAQ (0.2.91): a file entry reads nothing of its file on the window's thread. On macOS a
// profile whose history held files in Downloads kept 0.2.88 from starting: the new build, a new app
// to the privacy of macOS, was asked whether it might read that folder, and open() waited for the
// answer on the window's thread while the transcripts of the chats were built, so the window never
// came. The entries read their files on threads of their own now, and only once they are drawn.

#include "src/chatlog/chatlinecontentproxy.h"
#include "src/chatlog/chatmessage.h"
#include "src/chatlog/content/airalbumgrid.h"
#include "src/chatlog/content/filetransferwidget.h"
#include "src/model/air/airalbum.h"
#include "src/model/air/airbegintail.h"
#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/core/corefile.h"
#include "src/core/khandaqlimits.h"
#include "src/core/toxfile.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airvoicedecoder.h"
#include "src/model/air/airvoiceencoder.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/widget/air/airmediaparts.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoresettings.h"

#include <QAbstractButton>
#include <QApplication>
#include <QColor>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QFileInfo>
#include <QImage>
#include <QLabel>
#include <QSignalSpy>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QTextDocument>
#include <QThread>
#include <QThreadPool>
#include <QtTest/QtTest>

#include <cmath>
#include <memory>
#include <tuple>
#include <vector>

#ifdef Q_OS_UNIX
#include <cerrno>
#include <chrono>
#include <condition_variable>
#include <mutex>
#include <thread>

#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>
#endif

namespace {
/** Shows no dialog: a Settings needs someone to report to, and the test has nobody to ask. */
class QuietMessages : public IMessageBoxManager
{
public:
    void showInfo(const QString&, const QString&) override {}
    void showWarning(const QString&, const QString&) override {}
    void showError(const QString&, const QString&) override {}
    bool askQuestion(const QString&, const QString&, bool defaultAns, bool, bool) override
    {
        return defaultAns;
    }
    bool askQuestion(const QString&, const QString&, const QString&, const QString&,
                     bool defaultAns, bool) override
    {
        return defaultAns;
    }
    void confirmExecutableOpen(const QFileInfo&) override {}
};

const QDateTime fiveOClock(QDate(2026, 11, 29), QTime(17, 5));

ChatMessage::AirLook amina()
{
    ChatMessage::AirLook look;
    look.who = QStringLiteral("Amina");
    look.tone = 2;
    look.spokenWho = look.who;
    return look;
}

/** The entry of a file in its line (ChatMessage::createFileTransferMessage). */
FileTransferWidget* cardOf(const ChatLine& line)
{
    const auto* const proxy = qobject_cast<ChatLineContentProxy*>(line.getContent(1));
    return proxy ? qobject_cast<FileTransferWidget*>(proxy->getWidget()) : nullptr;
}

/** The box of the photo of an entry. */
QWidget* boxOf(const FileTransferWidget& card)
{
    return card.findChild<QWidget*>(QStringLiteral("filePreview"));
}

/** The button of action under an entry, while the entry offers it. */
QWidget* actionOf(const FileTransferWidget& card, Air::FileAction action)
{
    return card.findChild<QWidget*>(
        QStringLiteral("fileAction%1").arg(static_cast<int>(action)));
}

bool writePhoto(const QString& path, const QSize& size, const QColor& colour)
{
    QImage picture(size, QImage::Format_RGB32);
    picture.fill(colour);
    return picture.save(path, "PNG");
}

#ifdef Q_OS_UNIX
/**
 * Lets go a reader that waits in open() on the FIFO at path: a FIFO opens for writing without
 * waiting only while it has a reader, and closed at once it gives that reader its end. Tries for
 * withinMs, as the reader may not be there yet.
 * @return Whether a reader waited
 */
bool letReaderGo(const QString& path, int withinMs)
{
    const QByteArray name = QFile::encodeName(path);
    QElapsedTimer waited;
    waited.start();
    for (;;) {
        const int fd = ::open(name.constData(), O_WRONLY | O_NONBLOCK);
        if (fd >= 0) {
            ::close(fd);
            return true;
        }
        if (errno != ENXIO || waited.elapsed() >= withinMs) {
            return false;
        }
        QThread::msleep(10);
    }
}

/**
 * Should the window's thread open the FIFO at path, it would wait there for a writer for good:
 * after afterMs one comes from here, and the test fails rather than hangs.
 */
class Rescue
{
public:
    Rescue(const QString& path_, int afterMs_)
        : path{path_}
        , afterMs{afterMs_}
        , watch{[this] { run(); }}
    {
    }

    ~Rescue()
    {
        end();
    }

    Rescue(const Rescue&) = delete;
    Rescue& operator=(const Rescue&) = delete;

    /** Ends the watch. @return Whether a writer had to come */
    bool end()
    {
        {
            std::lock_guard<std::mutex> lock(mutex);
            done = true;
        }
        stop.notify_all();
        if (watch.joinable()) {
            watch.join();
        }
        return came;
    }

private:
    void run()
    {
        std::unique_lock<std::mutex> lock(mutex);
        if (stop.wait_for(lock, std::chrono::milliseconds(afterMs), [this] { return done; })) {
            return;
        }
        lock.unlock();
        came = letReaderGo(path, 1000);
    }

    const QString path;
    const int afterMs;
    std::mutex mutex;
    std::condition_variable stop;
    bool done = false;
    bool came = false;
    // Last: it starts once the rest is there.
    std::thread watch;
};
#endif
} // namespace

class TestFileTransferWidget : public QObject
{
    Q_OBJECT
public:
    explicit TestFileTransferWidget(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void cleanupTestCase();

    void aPhotoComesInItsBoxOnceItsEntryIsDrawn();
    void aPictureBeyondThreeByFourShowsItsMiddleInItsBox();
    void aFileThatIsGoneLosesItsActionsOnceRead();
    void aFileTheSystemHoldsHoldsNeitherTheWindowNorItsEnd();
    void aVoiceNoteThatWaitsOffersListenAndNoAccept();
    void aHeldFileOfCommunitySaysShowAndWaitsForATap();
    void aGroupFileThatWaitsForATapIsAcceptedDeclinedCancelledAndAskedForAgain();
    void aVideoOfTheirsBeforeItsBytesStandsInItsBoxAndSaysWhyItStopped();
    void theBoxBeforeTheBytesDrawsWhatItsBeginSaid();
    void aFileOfAPersonThatStoppedIsAskedForAgain();
    void anAlbumOfCommunityThatIsHereShowsAll();
    void aCellWhoseMarkAPlateHidesStillSaysItsStateAndActs();
    void ourFileThatGoesIntoAGroupStopsOnCancel();
    void ourGroupFileSaysItWaitsForOurNode();
    void anAlbumOfOursThatGoesStopsFromItsMenu();
    void anAlbumDrawsEachItemAsACellOfItsGrid();
    void anAlbumSaysItsProgressAndSendsAgainWhatFailed();
    void anAlbumIsLaidOutByShapesOnceEveryPictureIsHere();
    void anAudioFileThatIsHerePlaysUnderItsLine();
    void aVoiceNoteSaysItsLengthBeforeItIsDrawn();
    void anAlbumCellNamesItsFileAsText();
    void aFileKeptUncleanedShowsItsNameCleaned();
    void aFileGrownOverTheLimitIsNotSentAgain();
    void aPreviewSaysSoToAScreenReader();
    void aFileUnderWayIsDrawnTwiceASecondAndByItsClockOnlyOnScreen();

private:
    /**
     * The line of the file, laid out and counted in view, as a transcript built hidden at the start
     * has its lines (ChatWidget::checkVisibility counts those of a view nobody sees); not drawn.
     */
    ChatMessage::Ptr entryOf(const ToxFile& file);

    const QString home;
    QuietMessages messages;
    std::unique_ptr<Settings> settings;
    Style style;
    std::unique_ptr<SmileyPack> smileys;
    std::unique_ptr<DocumentCache> documents;
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    ToxCorePtr core;
};

void TestFileTransferWidget::initTestCase()
{
    // A Settings reads and writes the settings file of the Khandaq of this computer: it is made
    // only when that file lies in the home of the test.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        QSKIP("The settings would not stay in the test's home");
    }
    settings.reset(new Settings(messages));
    settings->setUseEmoticons(false);
    smileys.reset(new SmileyPack(*settings));
    std::ignore = smileys->getEmoticons();
    documents.reset(new DocumentCache(*smileys, *settings));
    // A file entry needs the files of a core: one that is never started or told of a node, so it
    // stays off every network.
    core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core to take the files of");
    }
}

void TestFileTransferWidget::cleanupTestCase()
{
    core.reset();
    documents.reset();
    smileys.reset();
    settings.reset();
}

ChatMessage::Ptr TestFileTransferWidget::entryOf(const ToxFile& file)
{
    const ChatMessage::Ptr line = ChatMessage::createFileTransferMessage(
        amina(), *core->getCoreFile(), file, fiveOClock, Air::EntryMarks{}, *documents, *smileys,
        *settings, style, messages);
    if (FileTransferWidget* const card = cardOf(*line)) {
        card->setConversation(false, QStringLiteral("Amina"), true);
    }
    for (int column = 0; column < line->getColumnCount(); ++column) {
        line->getContent(column)->visibilityChanged(true);
    }
    line->layout(560, QPointF(0, 0));
    return line;
}

/**
 * @brief KHANDAQ (inbox #170 and #177, docs/MEDIA-BOX.md section 3): a picture taller than 3:4
 * shows its middle at 3:4 in its box of 300 by 400, its top and its bottom left out; one wider than
 * 16:9 its middle at 16:9 in its box of 300 by 169, its sides left out. Neither is squashed.
 */
void TestFileTransferWidget::aPictureBeyondThreeByFourShowsItsMiddleInItsBox()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    struct Case
    {
        QString name;
        QSize size;
        QSize box;
        bool upright;
    };
    const Case cases[] = {
        Case{QStringLiteral("screen.png"), QSize(300, 900), QSize(300, 400), true},
        Case{QStringLiteral("pano.png"), QSize(1600, 400), QSize(300, 169), false}};
    for (const Case& one : cases) {
        // Red at both ends of its longer side, a tenth of it each; green between.
        QImage picture(one.size, QImage::Format_RGB32);
        picture.fill(QColor(0x20, 0xc0, 0x40));
        const QSize band = one.upright ? QSize(one.size.width(), one.size.height() / 10)
                                       : QSize(one.size.width() / 10, one.size.height());
        const QRect first(QPoint(0, 0), band);
        const QRect last = first.translated(one.size.width() - band.width(),
                                            one.size.height() - band.height());
        for (const QRect& end : {first, last}) {
            for (int y = end.top(); y <= end.bottom(); ++y) {
                for (int x = end.left(); x <= end.right(); ++x) {
                    picture.setPixelColor(x, y, QColor(0xd0, 0x20, 0x20));
                }
            }
        }
        const QString path = dir.filePath(one.name);
        QVERIFY(picture.save(path, "PNG"));
        ToxFile file(1, 0, one.name, path, static_cast<uint64_t>(QFileInfo(path).size()),
                     ToxFile::RECEIVING);
        file.status = ToxFile::FINISHED;
        const ChatMessage::Ptr line = entryOf(file);
        FileTransferWidget* const card = cardOf(*line);
        QWidget* const box = card ? boxOf(*card) : nullptr;
        if (!card || !box) {
            QFAIL("The picture has no entry with a box");
        }
        card->grab();
        QTRY_VERIFY_WITH_TIMEOUT(!box->isHidden(), 5000);
        QCOMPARE(box->size(), one.box);
        line->layout(560, QPointF(0, 0));
        const QImage shot = card->grab().toImage();
        const qreal ratio = shot.devicePixelRatio();
        // Two pixels in from each end of the box, along the picture's longer side: green, not red.
        const QRect inBox = box->rect().adjusted(2, 2, -2, -2);
        const QPoint ends[] = {one.upright ? QPoint(inBox.center().x(), inBox.top())
                                           : QPoint(inBox.left(), inBox.center().y()),
                               one.upright ? QPoint(inBox.center().x(), inBox.bottom())
                                           : QPoint(inBox.right(), inBox.center().y())};
        for (const QPoint& end : ends) {
            const QColor colour = shot.pixelColor(box->mapTo(card, end) * ratio);
            QVERIFY2(colour.green() > colour.red() + 60,
                     qPrintable(one.name + QStringLiteral(": ") + colour.name()));
        }
    }
}

/**
 * @brief A photo of the person that came shows in its box once its entry is drawn, read off the
 * window's thread: until then the entry is the line of a file, with its actions, however long it
 * waits. Another entry of the photo has it at once; one written again is read again.
 */
void TestFileTransferWidget::aPhotoComesInItsBoxOnceItsEntryIsDrawn()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("IMG_0412.png"));
    QVERIFY(writePhoto(path, QSize(300, 200), QColor(0x20, 0x40, 0xd0)));
    ToxFile file(1, 0, QStringLiteral("IMG_0412.png"), path,
                 static_cast<uint64_t>(QFileInfo(path).size()), ToxFile::RECEIVING);
    file.status = ToxFile::FINISHED;

    const ChatMessage::Ptr line = entryOf(file);
    FileTransferWidget* const card = cardOf(*line);
    QWidget* const box = card ? boxOf(*card) : nullptr;
    if (!card || !box) {
        QFAIL("The photo has no entry with a box");
    }
    const int lineHeight = card->heightForWidth(card->width());
    QTest::qWait(300);
    QVERIFY(box->isHidden());
    QCOMPARE(card->heightForWidth(card->width()), lineHeight);
    QVERIFY(actionOf(*card, Air::FileAction::Open));

    // Drawn: the photo comes in its box, 300 wide in its own shape (docs/MEDIA-BOX.md).
    QSignalSpy grew(card, &FileTransferWidget::heightChanged);
    card->grab();
    QTRY_VERIFY_WITH_TIMEOUT(!box->isHidden(), 5000);
    QCOMPARE(box->size(), QSize(300, 200));
    QVERIFY(card->heightForWidth(card->width()) > lineHeight);
    QVERIFY(!grew.isEmpty());
    QVERIFY(actionOf(*card, Air::FileAction::Open));
    line->layout(560, QPointF(0, 0));
    const QImage shot = card->grab().toImage();
    const QPoint middle = box->mapTo(card, box->rect().center()) * shot.devicePixelRatio();
    const QColor colour = shot.pixelColor(middle);
    QVERIFY2(colour.blue() > colour.red() + 60, qPrintable(colour.name()));

    // Kept: another entry of the photo has it at once, before it is drawn.
    const ChatMessage::Ptr again = entryOf(file);
    FileTransferWidget* const againCard = cardOf(*again);
    QWidget* const againBox = againCard ? boxOf(*againCard) : nullptr;
    if (!againBox) {
        QFAIL("The second entry of the photo has no box");
    }
    QVERIFY(!againBox->isHidden());
    QCOMPARE(againBox->size(), QSize(300, 200));

    // Written again: an entry of it shows what was kept until it is drawn, then the photo as it
    // is now.
    QVERIFY(writePhoto(path, QSize(150, 300), QColor(0xd0, 0x40, 0x20)));
    const ChatMessage::Ptr changed = entryOf(file);
    FileTransferWidget* const changedCard = cardOf(*changed);
    QWidget* const changedBox = changedCard ? boxOf(*changedCard) : nullptr;
    if (!changedCard || !changedBox) {
        QFAIL("The entry of the photo written again has no box");
    }
    QCOMPARE(changedBox->size(), QSize(300, 200));
    changedCard->grab();
    // Taller than 3:4: the box of 3:4, its middle shown (docs/MEDIA-BOX.md).
    QTRY_COMPARE_WITH_TIMEOUT(changedBox->size(), QSize(300, 400), 5000);
}

/**
 * @brief Until its file is read, an entry takes the file to be where the history has it: Open and
 * Show in folder stand under it. Read, a file that is gone leaves it the line of a file with
 * nothing to open.
 */
void TestFileTransferWidget::aFileThatIsGoneLosesItsActionsOnceRead()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("IMG_0413.png"));
    ToxFile file(2, 0, QStringLiteral("IMG_0413.png"), path, 4096, ToxFile::RECEIVING);
    file.status = ToxFile::FINISHED;

    const ChatMessage::Ptr line = entryOf(file);
    FileTransferWidget* const card = cardOf(*line);
    QWidget* const box = card ? boxOf(*card) : nullptr;
    if (!card || !box) {
        QFAIL("The file has no entry");
    }
    QVERIFY(actionOf(*card, Air::FileAction::Open));
    QVERIFY(actionOf(*card, Air::FileAction::ShowInFolder));
    card->grab();
    QTRY_VERIFY_WITH_TIMEOUT(!actionOf(*card, Air::FileAction::Open), 5000);
    QVERIFY(!actionOf(*card, Air::FileAction::ShowInFolder));
    QVERIFY(box->isHidden());
}

/**
 * @brief A file whose open() the system holds, as macOS holds one of Downloads until its question
 * is answered, holds neither the window's thread nor the end of the app. Built, laid out and
 * counted in view its entry opens nothing; drawn, it opens the file on a thread of its own, which
 * waits there; it goes without waiting for that thread, and the global pool of threads, which the
 * application waits for as it ends, has nothing of it.
 */
void TestFileTransferWidget::aFileTheSystemHoldsHoldsNeitherTheWindowNorItsEnd()
{
#ifndef Q_OS_UNIX
    QSKIP("A FIFO holds open() here as the system holds it");
#else
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    // A FIFO holds open() until a writer comes.
    const QString path = dir.filePath(QStringLiteral("IMG_0414.png"));
    QVERIFY(::mkfifo(QFile::encodeName(path).constData(), 0600) == 0);
    // Ours: the photo of a file of ours shows whether or not the file is there, so the entry once
    // read it as it was built.
    ToxFile file(3, 0, QStringLiteral("IMG_0414.png"), path, 4096, ToxFile::SENDING);
    file.status = ToxFile::FINISHED;

    Rescue rescue(path, 10000);
    QElapsedTimer took;
    took.start();
    ChatMessage::Ptr line = entryOf(file);
    FileTransferWidget* const card = cardOf(*line);
    if (!card) {
        QFAIL("The file has no entry");
    }
    QTest::qWait(200);
    QVERIFY2(!letReaderGo(path, 0), "The file was opened before its entry was drawn");
    card->grab();
    QVERIFY2(!rescue.end(), "The window's thread opened the file and waited there");
    QVERIFY(took.elapsed() < 5000);

    took.restart();
    line.reset();
    QVERIFY(took.elapsed() < 1000);
    QVERIFY(QThreadPool::globalInstance()->waitForDone(1000));
    // The read waited in open() all along. Let go, it finds the end of the FIFO, no picture, and
    // its entry gone.
    QVERIFY2(letReaderGo(path, 5000), "No read of the file waited in open()");
    QTest::qWait(200);
#endif
}

/**
 * @brief KHANDAQ (inbox #86): a voice note of the person that waits offers Listen, which takes it,
 * and Decline, but no Accept beside them: on Windows an Accept showed with it and went once the note
 * was played. Any other file that waits keeps Accept and Decline.
 */
void TestFileTransferWidget::aVoiceNoteThatWaitsOffersListenAndNoAccept()
{
    ToxFile note(3, 0, QStringLiteral("voice_3F9A2C71.file.m4a"), QString(), 41000,
                 ToxFile::RECEIVING);
    QCOMPARE(note.status, ToxFile::INITIALIZING);
    const ChatMessage::Ptr noteLine = entryOf(note);
    const FileTransferWidget* const noteCard = cardOf(*noteLine);
    if (!noteCard) {
        QFAIL("The voice note has no entry");
    }
    QVERIFY(!actionOf(*noteCard, Air::FileAction::Accept));
    QVERIFY(actionOf(*noteCard, Air::FileAction::Decline));
    const auto* const listen = noteCard->findChild<QWidget*>(QStringLiteral("voiceListen"));
    QVERIFY(listen);
    QVERIFY(listen->isEnabled());

    ToxFile file(4, 0, QStringLiteral("route-to-the-camp.pdf"), QString(), 284000,
                 ToxFile::RECEIVING);
    const ChatMessage::Ptr fileLine = entryOf(file);
    const FileTransferWidget* const fileCard = cardOf(*fileLine);
    if (!fileCard) {
        QFAIL("The file has no entry");
    }
    QVERIFY(actionOf(*fileCard, Air::FileAction::Accept));
    QVERIFY(actionOf(*fileCard, Air::FileAction::Decline));
}

/**
 * @brief KHANDAQ (inbox #106): a file of Khandaq Community that came whole is here already, held in
 * memory: its entry says Show, not Accept, which on Windows said that a file still had to come
 * though a tap showed it at once. Nothing of it is drawn before the tap, and a screen reader hears
 * that it waits for one. The tap writes it the group's way (heldFileAccepted).
 */
void TestFileTransferWidget::aHeldFileOfCommunitySaysShowAndWaitsForATap()
{
    ToxFile file(6, 0, QStringLiteral("dunes.png"), QString(), 52000, ToxFile::RECEIVING);
    QCOMPARE(file.status, ToxFile::INITIALIZING);
    QVERIFY(file.filePath.isEmpty());
    // The window holds it (Widget::onGroupFileReceived).
    file.held = true;
    const ChatMessage::Ptr line = entryOf(file);
    FileTransferWidget* const card = cardOf(*line);
    if (!card) {
        QFAIL("The file has no entry");
    }
    card->setConversation(true, QStringLiteral("Khandaq Community"), true);
    // The buttons of the entry as a file of a person go once the loop lets them.
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);

    QCOMPARE(card->offeredActions(), QVector<Air::FileAction>{Air::FileAction::Show});
    auto* const show = qobject_cast<QAbstractButton*>(actionOf(*card, Air::FileAction::Show));
    QVERIFY(show);
    QCOMPARE(show->text(), QStringLiteral("Show"));
    QVERIFY(!actionOf(*card, Air::FileAction::Accept));
    QVERIFY(!actionOf(*card, Air::FileAction::Decline));
    QVERIFY(!card->asksWhereToSave());
    // KHANDAQ (task 24, docs/LARGE-FILES.md section 11.1): it stands in the box of a photo, which
    // shows nothing of it before the tap.
    QVERIFY(card->showsBoxBeforeBytes());
    // The name, the size, then the wait.
    const QString spoken = card->accessibleName();
    QVERIFY2(spoken.startsWith(QStringLiteral("dunes.png, ")), qPrintable(spoken));
    QVERIFY2(spoken.endsWith(QStringLiteral(", The file waits for your click")), qPrintable(spoken));
    QCOMPARE(spoken.count(QStringLiteral(", ")), 2);

    QStringList shown;
    connect(card, &FileTransferWidget::heldFileAccepted, this,
            [&shown](const ToxFile& held) { shown.append(held.fileName); });
    show->click();
    QCOMPARE(shown, QStringList{QStringLiteral("dunes.png")});
}

/**
 * @brief KHANDAQ (inbox #106, task 14): a file of a member that the downloads rule leaves to a tap
 * shows its size and offers Accept and Decline, which ask nothing of where it goes: it goes where the
 * files of its group go, by the window (groupFileWanted). One that comes offers Cancel, and one
 * that stopped Download again, which asks its sender for it again.
 */
void TestFileTransferWidget::aGroupFileThatWaitsForATapIsAcceptedDeclinedCancelledAndAskedForAgain()
{
    ToxFile file(7, 0, QStringLiteral("lecture.mp4"), QString(), 250000000, ToxFile::RECEIVING);
    file.resumeFileId = QByteArray(32, '\x52');
    const ChatMessage::Ptr line = entryOf(file);
    FileTransferWidget* const card = cardOf(*line);
    if (!card) {
        QFAIL("The file has no entry");
    }
    card->setConversation(true, QStringLiteral("Study circle"), true);
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
    QCOMPARE(card->offeredActions(),
             (QVector<Air::FileAction>{Air::FileAction::Accept, Air::FileAction::Decline}));
    QVERIFY(!card->asksWhereToSave());
    QVERIFY2(card->accessibleName().contains(QStringLiteral("250 MB")),
             qPrintable(card->accessibleName()));

    QList<bool> asked;
    connect(card, &FileTransferWidget::groupFileWanted, this,
            [&asked](const ToxFile& wanted, bool want) {
                QCOMPARE(wanted.resumeFileId, QByteArray(32, '\x52'));
                asked.append(want);
            });
    auto* const accept = qobject_cast<QAbstractButton*>(actionOf(*card, Air::FileAction::Accept));
    QVERIFY(accept);
    accept->click();
    QCOMPARE(asked, QList<bool>{true});
    card->perform(Air::FileAction::Decline);
    QCOMPARE(asked, (QList<bool>{true, false}));

    // It comes: Cancel stops it here.
    file.status = ToxFile::TRANSMITTING;
    file.progress.addSample(1000000, QTime::currentTime());
    card->onFileTransferUpdate(file);
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
    QCOMPARE(card->offeredActions(), QVector<Air::FileAction>{Air::FileAction::Cancel});
    card->perform(Air::FileAction::Cancel);
    QCOMPARE(asked, (QList<bool>{true, false, false}));

    // Stopped: Download again, in words, asks for it again.
    file.status = ToxFile::CANCELED;
    card->onFileTransferUpdate(file);
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
    QCOMPARE(card->offeredActions(), QVector<Air::FileAction>{Air::FileAction::DownloadAgain});
    auto* const again =
        qobject_cast<QAbstractButton*>(actionOf(*card, Air::FileAction::DownloadAgain));
    QVERIFY(again);
    QCOMPARE(again->text(), QStringLiteral("Download again"));
    again->click();
    QCOMPARE(asked, (QList<bool>{true, false, false, true}));
}

/**
 * @brief KHANDAQ (task 24, D1, docs/LARGE-FILES.md section 11.3): the box of a video of a member
 * before its bytes takes the shape its BEGIN said, draws its poster blurred and says its length; a
 * file of Khandaq Community held for Show keeps its poster until the tap, its shape and length not.
 */
void TestFileTransferWidget::theBoxBeforeTheBytesDrawsWhatItsBeginSaid()
{
    QImage frame(640, 360, QImage::Format_RGB32);
    frame.fill(QColor(46, 134, 171));
    Air::BeginTail::Tail tail;
    tail.valid = true;
    tail.kind = Air::LargeFiles::TheirKind::Video;
    tail.shape = QSize(1280, 720);
    tail.durationMs = 65000;
    tail.poster = Air::BeginTail::posterOf(frame);
    QVERIFY(Air::BeginTail::posterDrawn(tail.poster));
    const QByteArray id(32, '\x5a');
    Air::BeginTail::Kept::keep(id, tail);

    ToxFile file(9, 0, QStringLiteral("lesson.mp4"), QString(), 155100000, ToxFile::RECEIVING);
    file.resumeFileId = id;
    file.status = ToxFile::TRANSMITTING;
    const ChatMessage::Ptr line = entryOf(file);
    FileTransferWidget* const card = cardOf(*line);
    if (!card) {
        QFAIL("The file has no entry");
    }
    card->setConversation(true, QStringLiteral("Book club"), true);
    card->setSender(QStringLiteral("CyberNattor Win"), true);
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
    QVERIFY(card->showsBoxBeforeBytes());
    QCOMPARE(card->pictureShape(), QSize(1280, 720));
    QVERIFY(card->showsPosterBeforeBytes());
    QCOMPARE(card->shownLength(), AirStrings::durationText(65));

    // A video held upright stands in the box it has once its bytes are here: 3:4, its middle
    // shown (docs/MEDIA-BOX.md); it was held to the height of a photo's box before its bytes.
    Air::BeginTail::Tail upright = tail;
    upright.shape = QSize(1080, 1920);
    const QByteArray uprightId(32, '\x5c');
    Air::BeginTail::Kept::keep(uprightId, upright);
    ToxFile tall(12, 0, QStringLiteral("reel.mp4"), QString(), 155100000, ToxFile::RECEIVING);
    tall.resumeFileId = uprightId;
    tall.status = ToxFile::TRANSMITTING;
    const ChatMessage::Ptr tallLine = entryOf(tall);
    FileTransferWidget* const tallCard = cardOf(*tallLine);
    QVERIFY(tallCard);
    tallCard->setConversation(true, QStringLiteral("Book club"), true);
    QCOMPARE(tallCard->pictureShape(), QSize(1080, 1920));
    QWidget* const tallBox = boxOf(*tallCard);
    QVERIFY(tallBox);
    QCOMPARE(tallBox->size(), QSize(300, 400));

    // Without a tail, the box of section 11.1 and nothing of the file.
    ToxFile plain(10, 0, QStringLiteral("other.mp4"), QString(), 155100000, ToxFile::RECEIVING);
    plain.resumeFileId = QByteArray(32, '\x5b');
    plain.status = ToxFile::TRANSMITTING;
    const ChatMessage::Ptr plainLine = entryOf(plain);
    FileTransferWidget* const plainCard = cardOf(*plainLine);
    QVERIFY(plainCard);
    plainCard->setConversation(true, QStringLiteral("Book club"), true);
    QCOMPARE(plainCard->pictureShape(), QSize(16, 9));
    QVERIFY(!plainCard->showsPosterBeforeBytes());
    QVERIFY(plainCard->shownLength().isEmpty());

    // Held in Khandaq Community: nothing of the file before Show, its shape and length aside.
    ToxFile held(11, 0, QStringLiteral("lesson.mp4"), QString(), 155100000, ToxFile::RECEIVING);
    held.resumeFileId = id;
    held.held = true;
    const ChatMessage::Ptr heldLine = entryOf(held);
    FileTransferWidget* const heldCard = cardOf(*heldLine);
    QVERIFY(heldCard);
    heldCard->setConversation(true, QStringLiteral("Khandaq Community"), true);
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
    QVERIFY(heldCard->offeredActions().contains(Air::FileAction::Show));
    QVERIFY(heldCard->showsBoxBeforeBytes());
    QCOMPARE(heldCard->pictureShape(), QSize(1280, 720));
    QVERIFY(!heldCard->showsPosterBeforeBytes());
    Air::BeginTail::Kept::clear();
}

/**
 * @brief KHANDAQ (task 24, docs/LARGE-FILES.md section 11): a video of a member before its bytes
 * stands in the box of a video, with nothing of it, and a click on the box takes it; a file stays
 * the line of a file. One that stopped says why by its sender: offline now, or nothing came from
 * them. It stood as the line of a file until every byte was here.
 */
void TestFileTransferWidget::aVideoOfTheirsBeforeItsBytesStandsInItsBoxAndSaysWhyItStopped()
{
    ToxFile file(8, 0, QStringLiteral("how to get round the blocks.mp4"), QString(), 155100000,
                 ToxFile::RECEIVING);
    file.resumeFileId = QByteArray(32, '\x53');
    const ChatMessage::Ptr line = entryOf(file);
    FileTransferWidget* const card = cardOf(*line);
    if (!card) {
        QFAIL("The file has no entry");
    }
    card->setConversation(true, QStringLiteral("Khandaq Community"), true);
    card->setSender(QStringLiteral("CyberNattor Win"), false);
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
    QVERIFY2(card->showsBoxBeforeBytes(),
             "a video of theirs before its bytes stood as the line of a file");
    QCOMPARE(card->pictureShape(), QSize(16, 9));

    // Under way, then stopped while its sender is away: the box stays, and the words say why.
    file.status = ToxFile::TRANSMITTING;
    file.progress.addSample(1000000, QTime::currentTime());
    card->onFileTransferUpdate(file);
    QVERIFY(card->showsBoxBeforeBytes());
    // The box draws the bar along its foot; the line's own stood as a dot while little had come.
    const QWidget* const rowBar = card->findChild<QWidget*>(QStringLiteral("fileBar"));
    QVERIFY(rowBar);
    QVERIFY(!rowBar->isVisibleTo(card));
    file.status = ToxFile::BROKEN;
    card->onFileTransferUpdate(file);
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
    QVERIFY(card->showsBoxBeforeBytes());
    QCOMPARE(card->offeredActions(), QVector<Air::FileAction>{Air::FileAction::DownloadAgain});
    const QString offline = QStringLiteral("is offline. Download it again when they are back.");
    QVERIFY2(card->accessibleName().contains(offline),
             qPrintable(card->accessibleName()));
    card->setSender(QStringLiteral("CyberNattor Win"), true);
    QVERIFY2(card->accessibleName().contains(QStringLiteral("Nothing came from")),
             qPrintable(card->accessibleName()));

    // A file of theirs is the line of a file.
    ToxFile notes(9, 0, QStringLiteral("notes.pdf"), QString(), 5000000, ToxFile::RECEIVING);
    const ChatMessage::Ptr noteLine = entryOf(notes);
    FileTransferWidget* const noteCard = cardOf(*noteLine);
    QVERIFY(noteCard);
    noteCard->setConversation(true, QStringLiteral("Khandaq Community"), true);
    QVERIFY(!noteCard->showsBoxBeforeBytes());
}

/**
 * @brief KHANDAQ (inbox #106, task 14, docs/LARGE-FILES.md section 10): a file of a person that
 * stopped, or was declined or cancelled here, offers Download again, which asks its sender to offer
 * it again: the offer that answers is taken (CoreFile::takeAskedAgain). One its sender cancelled
 * offers nothing.
 */
void TestFileTransferWidget::aFileOfAPersonThatStoppedIsAskedForAgain()
{
    // Transfer 0 of friend 11.
    ToxFile file(0, 11, QStringLiteral("lecture.mp4"), QString(), 250000000, ToxFile::RECEIVING);
    file.resumeFileId = QByteArray(32, '\x61');
    file.status = ToxFile::CANCELED;
    const ChatMessage::Ptr line = entryOf(file);
    FileTransferWidget* const card = cardOf(*line);
    if (!card) {
        QFAIL("The file has no entry");
    }
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
    QCOMPARE(card->offeredActions(), QVector<Air::FileAction>{Air::FileAction::DownloadAgain});
    CoreFile& coreFile = *core->getCoreFile();
    QVERIFY(!coreFile.takeAskedAgain(11, file.resumeFileId));
    auto* const again =
        qobject_cast<QAbstractButton*>(actionOf(*card, Air::FileAction::DownloadAgain));
    QVERIFY(again);
    QCOMPARE(again->text(), QStringLiteral("Download again"));
    again->click();
    QVERIFY(coreFile.takeAskedAgain(11, file.resumeFileId));
    QVERIFY(!coreFile.takeAskedAgain(11, file.resumeFileId));

    // Its sender cancelled it: there is nothing to ask for.
    file.cancelledThere = true;
    card->onFileTransferUpdate(file);
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
    QVERIFY(card->offeredActions().isEmpty());
}

/**
 * @brief KHANDAQ (inbox #106): an album of Khandaq Community whose items are here already offers
 * Show all, not Download all, which asked for a folder: each item goes the group's way at once.
 * A cell of it says to a screen reader that it waits for a tap.
 */
/**
 * @brief KHANDAQ (task 14, DESIGN-media-albums.md 1.2): a plate over the grid that leaves a cell no
 * room for its mark (the time, as tall as at the largest text) hides the mark; the cell still says
 * its state to a screen reader, and a click where the mark stood does what the item waits for.
 * Once the plate goes the marks are in the middle of their cells again.
 */
void TestFileTransferWidget::aCellWhoseMarkAPlateHidesStillSaysItsStateAndActs()
{
    Air::Album::Tag shape;
    shape.albumId = QByteArray(Air::Album::albumIdBytes, '\x44');
    shape.count = 2;
    QVector<AirAlbumGrid::Cell> cells(2);
    for (const int index : {0, 1}) {
        Air::Album::Tag tag = shape;
        tag.index = index;
        ToxFile file(static_cast<uint32_t>(40 + index), 0,
                     QStringLiteral("cliffs %1.jpg").arg(index), QString(), 64000,
                     ToxFile::RECEIVING);
        file.resumeFileId = Air::Album::makeTag(tag);
        file.held = true;
        cells[index].here = true;
        cells[index].file = file;
    }
    auto* const grid = new AirAlbumGrid(*core->getCoreFile(), *settings, style, messages);
    grid->setConversation(true, QStringLiteral("Khandaq Community"), true);
    grid->setAlbum(cells, QString());
    const ChatMessage::Ptr line =
        ChatMessage::createAlbumMessage(amina(), grid, fiveOClock, Air::EntryMarks{},
                                        QString(), *documents, *smileys, *settings, style);
    for (int column = 0; column < line->getColumnCount(); ++column) {
        line->getContent(column)->visibilityChanged(true);
    }
    line->layout(560, QPointF(0, 0));
    QCoreApplication::processEvents();

    const QList<FileTransferWidget*> entries = grid->findChildren<FileTransferWidget*>();
    QCOMPARE(entries.size(), 2);
    QStringList said;
    // What the middle of a cell shows: its mark, then the ground the plate leaves (beside the mark's disc).
    const auto drawnAt = [](FileTransferWidget* entry, const QPoint& at) {
        return entry->grab().toImage().pixelColor(at);
    };
    QVector<QColor> marked;
    for (FileTransferWidget* const entry : entries) {
        QVERIFY2(!entry->cellMarks().state.isEmpty(), "a cell that waits for a click has no mark");
        said.append(entry->accessibleName());
        marked.append(drawnAt(entry, QRect(QPoint(), entry->geometry().size()).center()));
    }
    // The time as tall as at the largest text: all of the grid under it but its top 8.
    grid->setMetaPlate(QRectF(0, 8, grid->width(), grid->height() - 8));
    for (int i = 0; i < entries.size(); ++i) {
        FileTransferWidget* const entry = entries.at(i);
        QVERIFY2(entry->placedCellMarks().markHidden, "a mark stands under the plate");
        const QPoint middle = QRect(QPoint(), entry->geometry().size()).center();
        const QColor ground = drawnAt(entry, QPoint(4, middle.y()));
        QVERIFY2(marked.at(i) != ground, "the mark was not drawn in the middle before the plate");
        QCOMPARE(drawnAt(entry, middle), ground);
        QCOMPARE(entry->accessibleName(), said.at(i));
        QVERIFY2(entry->accessibleName().endsWith(QStringLiteral(", The file waits for your click")),
                 qPrintable(entry->accessibleName()));
    }

    QStringList shown;
    connect(grid, &AirAlbumGrid::heldFileAccepted, this,
            [&shown](const ToxFile& held) { shown.append(held.fileName); });
    for (FileTransferWidget* const entry : entries) {
        // Where its mark stood, in its middle.
        const QPoint middle = QRect(QPoint(), entry->geometry().size()).center();
        QWidget* const box = entry->childAt(middle);
        QVERIFY2(box, "nothing takes the click in the middle of the cell");
        QTest::mouseClick(box, Qt::LeftButton, Qt::NoModifier, box->mapFrom(entry, middle));
    }
    QTRY_COMPARE_WITH_TIMEOUT(shown.size(), 2, 5000);
    shown.sort();
    QCOMPARE(shown, (QStringList{QStringLiteral("cliffs 0.jpg"), QStringLiteral("cliffs 1.jpg")}));

    grid->setMetaPlate(QRectF());
    for (const FileTransferWidget* const entry : entries) {
        const Air::Album::PlacedMarks placed = entry->placedCellMarks();
        QVERIFY(!placed.markHidden);
        QCOMPARE(placed.mark.center(), QRectF(QPointF(), QSizeF(entry->geometry().size())).center());
    }
}

void TestFileTransferWidget::anAlbumOfCommunityThatIsHereShowsAll()
{
    Air::Album::Tag shape;
    shape.albumId = QByteArray(Air::Album::albumIdBytes, '\x43');
    shape.count = 2;
    QVector<AirAlbumGrid::Cell> cells(2);
    for (const int index : {0, 1}) {
        Air::Album::Tag tag = shape;
        tag.index = index;
        ToxFile file(static_cast<uint32_t>(30 + index), 0,
                     QStringLiteral("dunes %1.jpg").arg(index), QString(), 64000,
                     ToxFile::RECEIVING);
        file.resumeFileId = Air::Album::makeTag(tag);
        file.held = true;
        cells[index].here = true;
        cells[index].file = file;
    }
    auto* const grid = new AirAlbumGrid(*core->getCoreFile(), *settings, style, messages);
    grid->setConversation(true, QStringLiteral("Khandaq Community"), true);
    grid->setAlbum(cells, QString());
    const ChatMessage::Ptr line =
        ChatMessage::createAlbumMessage(amina(), grid, fiveOClock, Air::EntryMarks{},
                                        QString(), *documents, *smileys, *settings, style);
    for (int column = 0; column < line->getColumnCount(); ++column) {
        line->getContent(column)->visibilityChanged(true);
    }
    line->layout(560, QPointF(0, 0));
    QCoreApplication::processEvents();

    QVERIFY(grid->offersShow());
    QVERIFY(!grid->offersAccept());
    const QList<FileTransferWidget*> entries = grid->findChildren<FileTransferWidget*>();
    QCOMPARE(entries.size(), 2);
    for (const FileTransferWidget* const entry : entries) {
        QCOMPARE(entry->offeredActions(), QVector<Air::FileAction>{Air::FileAction::Show});
        QVERIFY2(entry->accessibleName().endsWith(QStringLiteral(", The file waits for your click")),
                 qPrintable(entry->accessibleName()));
    }

    QStringList shown;
    connect(grid, &AirAlbumGrid::heldFileAccepted, this,
            [&shown](const ToxFile& held) { shown.append(held.fileName); });
    QVERIFY(grid->showAll());
    shown.sort();
    QCOMPARE(shown, (QStringList{QStringLiteral("dunes 0.jpg"), QStringLiteral("dunes 1.jpg")}));
}

/**
 * @brief KHANDAQ (inbox #106, PARITY MED-12): a file of ours that goes into a group, or waits there
 * for a member, offers Cancel alone, as on the phones, and no Pause: the click tells the window
 * which file (groupFileSendCancelled), which stops it in the core. Then it says it was not sent.
 */
void TestFileTransferWidget::ourFileThatGoesIntoAGroupStopsOnCancel()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    ToxFile file(6, 0, QStringLiteral("wrong video.mp4"), dir.filePath(QStringLiteral("wrong.mp4")),
                 52000, ToxFile::SENDING);
    file.resumeFileId = QByteArray(32, '\x61');
    file.status = ToxFile::TRANSMITTING;
    const ChatMessage::Ptr line = entryOf(file);
    FileTransferWidget* const card = cardOf(*line);
    if (!card) {
        QFAIL("The file has no entry");
    }
    card->setConversation(true, QStringLiteral("Khandaq Community"), true);
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);

    QVector<QByteArray> cancelled;
    connect(card, &FileTransferWidget::groupFileSendCancelled, this,
            [&cancelled](const ToxFile& going) { cancelled.append(going.resumeFileId); });
    for (const ToxFile::FileStatus status : {ToxFile::TRANSMITTING, ToxFile::PAUSED}) {
        file.status = status;
        card->onFileTransferUpdate(file);
        QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
        QCOMPARE(card->offeredActions(), QVector<Air::FileAction>{Air::FileAction::Cancel});
        QVERIFY(!actionOf(*card, Air::FileAction::Pause));
        auto* const cancel =
            qobject_cast<QAbstractButton*>(actionOf(*card, Air::FileAction::Cancel));
        QVERIFY(cancel);
        cancel->click();
    }
    QCOMPARE(cancelled, (QVector<QByteArray>{file.resumeFileId, file.resumeFileId}));

    // The window said it is cancelled: not sent, and nothing more to do with it here.
    file.status = ToxFile::CANCELED;
    card->onFileTransferUpdate(file);
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
    QVERIFY(card->offeredActions().isEmpty());
    QVERIFY(!actionOf(*card, Air::FileAction::Cancel));
    // KHANDAQ (inbox #106, task 14): a file of a member stops here alone: its Cancel tells the
    // window to stop taking it (groupFileWanted), never to stop a send of ours.
    ToxFile theirs(7, 0, QStringLiteral("their video.mp4"), QString(), 52000, ToxFile::RECEIVING);
    theirs.status = ToxFile::TRANSMITTING;
    const ChatMessage::Ptr theirLine = entryOf(theirs);
    FileTransferWidget* const theirCard = cardOf(*theirLine);
    QVERIFY(theirCard);
    theirCard->setConversation(true, QStringLiteral("Khandaq Community"), true);
    QCOMPARE(theirCard->offeredActions(), QVector<Air::FileAction>{Air::FileAction::Cancel});
    QSignalSpy oursStopped(theirCard, &FileTransferWidget::groupFileSendCancelled);
    QSignalSpy theirsStopped(theirCard, &FileTransferWidget::groupFileWanted);
    theirCard->perform(Air::FileAction::Cancel);
    QCOMPARE(oursStopped.count(), 0);
    QCOMPARE(theirsStopped.count(), 1);
    QCOMPARE(theirsStopped.at(0).at(1).toBool(), false);
}

/**
 * @brief KHANDAQ (inbox #106): the cells of an album have no buttons, so an album of ours whose
 * items still go stops from its menu, Cancel sending: each item that goes, none that went.
 */
void TestFileTransferWidget::anAlbumOfOursThatGoesStopsFromItsMenu()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    Air::Album::Tag shape;
    shape.albumId = QByteArray(Air::Album::albumIdBytes, '\x44');
    shape.count = 3;
    QVector<AirAlbumGrid::Cell> cells(3);
    for (const int index : {0, 1, 2}) {
        Air::Album::Tag tag = shape;
        tag.index = index;
        ToxFile file(static_cast<uint32_t>(40 + index), 0, QStringLiteral("trip %1.jpg").arg(index),
                     dir.filePath(QStringLiteral("trip %1.jpg").arg(index)), 64000,
                     ToxFile::SENDING);
        file.resumeFileId = Air::Album::makeTag(tag);
        file.status = index == 2 ? ToxFile::FINISHED : ToxFile::TRANSMITTING;
        cells[index].here = true;
        cells[index].file = file;
    }
    auto* const grid = new AirAlbumGrid(*core->getCoreFile(), *settings, style, messages);
    grid->setConversation(true, QStringLiteral("Khandaq Community"), true);
    grid->setAlbum(cells, QString());
    const ChatMessage::Ptr line =
        ChatMessage::createAlbumMessage(amina(), grid, fiveOClock, Air::EntryMarks{},
                                        QString(), *documents, *smileys, *settings, style);
    for (int column = 0; column < line->getColumnCount(); ++column) {
        line->getContent(column)->visibilityChanged(true);
    }
    line->layout(560, QPointF(0, 0));
    QCoreApplication::processEvents();

    QVERIFY(grid->offersCancel());
    QVERIFY(!grid->offersShow());
    QStringList cancelled;
    connect(grid, &AirAlbumGrid::groupFileSendCancelled, this,
            [&cancelled](const ToxFile& going) { cancelled.append(going.fileName); });
    QVERIFY(grid->cancelAll());
    cancelled.sort();
    QCOMPARE(cancelled, (QStringList{QStringLiteral("trip 0.jpg"), QStringLiteral("trip 1.jpg")}));
}

/**
 * @brief KHANDAQ (UX-1, 03.12.2026): an entry of ours that waits in a group, and each cell of an
 * album of ours, says it waits for our own node while the node is not online, and for the members
 * once it is (Air::FileFacts::network).
 */
void TestFileTransferWidget::ourGroupFileSaysItWaitsForOurNode()
{
    const QString offline = AirStrings::text(AirStrings::Text::ComposeHintSelfOffline);
    const QString connecting = AirStrings::text(AirStrings::Text::ComposeHintSelfConnecting);
    const QString members = AirStrings::text(AirStrings::Text::FileWaitsMembers);
    const auto says = [](const QWidget& entry, const QString& words) {
        for (const QLabel* const label : entry.findChildren<QLabel*>()) {
            if (label->text() == words && !label->isHidden()) {
                return true;
            }
        }
        return false;
    };

    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    ToxFile file(8, 0, QStringLiteral("minutes.pdf"), dir.filePath(QStringLiteral("minutes.pdf")),
                 52000, ToxFile::SENDING);
    file.status = ToxFile::PAUSED;
    const ChatMessage::Ptr line = entryOf(file);
    FileTransferWidget* const card = cardOf(*line);
    if (!card) {
        QFAIL("The file has no entry");
    }
    card->setConversation(true, QStringLiteral("Files test"), true, Air::NetworkState::Offline);
    QVERIFY(says(*card, offline));
    QVERIFY(!says(*card, members));
    QCOMPARE(card->offeredActions(), QVector<Air::FileAction>{Air::FileAction::Cancel});
    card->setConversation(true, QStringLiteral("Files test"), true, Air::NetworkState::Connecting);
    QVERIFY(says(*card, connecting));
    card->setConversation(true, QStringLiteral("Files test"), true, Air::NetworkState::Relay);
    QVERIFY(says(*card, members));
    QVERIFY(!says(*card, connecting));

    // The cells of an album hear it from their grid.
    Air::Album::Tag shape;
    shape.albumId = QByteArray(Air::Album::albumIdBytes, '\x23');
    shape.count = 2;
    QVector<AirAlbumGrid::Cell> cells(2);
    for (const int index : {0, 1}) {
        Air::Album::Tag tag = shape;
        tag.index = index;
        ToxFile item(static_cast<uint32_t>(50 + index), 0, QStringLiteral("hall %1.jpg").arg(index),
                     dir.filePath(QStringLiteral("hall %1.jpg").arg(index)), 64000,
                     ToxFile::SENDING);
        item.resumeFileId = Air::Album::makeTag(tag);
        item.status = ToxFile::PAUSED;
        cells[index].here = true;
        cells[index].file = item;
    }
    auto* const grid = new AirAlbumGrid(*core->getCoreFile(), *settings, style, messages);
    grid->setConversation(true, QStringLiteral("Files test"), true, Air::NetworkState::Offline);
    grid->setAlbum(cells, QString());
    const ChatMessage::Ptr album =
        ChatMessage::createAlbumMessage(amina(), grid, fiveOClock, Air::EntryMarks{},
                                        QString(), *documents, *smileys, *settings, style);
    for (int column = 0; column < album->getColumnCount(); ++column) {
        album->getContent(column)->visibilityChanged(true);
    }
    album->layout(560, QPointF(0, 0));
    QCoreApplication::processEvents();
    const QList<FileTransferWidget*> entries = grid->findChildren<FileTransferWidget*>();
    QCOMPARE(entries.size(), 2);
    for (const FileTransferWidget* const entry : entries) {
        QVERIFY2(entry->accessibleName().endsWith(offline), qPrintable(entry->accessibleName()));
    }
    grid->setConversation(true, QStringLiteral("Files test"), true, Air::NetworkState::Direct);
    for (const FileTransferWidget* const entry : entries) {
        QVERIFY2(entry->accessibleName().endsWith(members), qPrintable(entry->accessibleName()));
    }
    grid->setConversation(true, QStringLiteral("Files test"), true, Air::NetworkState::Connecting);
    for (const FileTransferWidget* const entry : entries) {
        QVERIFY2(entry->accessibleName().endsWith(connecting), qPrintable(entry->accessibleName()));
    }
}

/**
 * @brief KHANDAQ (30.11.2026, DESIGN-media-albums.md 1.2, 4.1): an album is one entry: its grid as
 * wide as its bubble, each item that came a cell of its size that keeps the state of its file
 * (here waiting for Accept, which a tap does), an item that has not come an empty cell, the caption
 * under it; mirrored in a language written from the right.
 */
void TestFileTransferWidget::anAlbumDrawsEachItemAsACellOfItsGrid()
{
    Air::Album::Tag shape;
    shape.albumId = QByteArray(Air::Album::albumIdBytes, '\x21');
    shape.count = 3;
    QVector<AirAlbumGrid::Cell> cells(3);
    for (const int index : {0, 2}) {
        Air::Album::Tag tag = shape;
        tag.index = index;
        ToxFile file(static_cast<uint32_t>(10 + index), 0,
                     QStringLiteral("sea %1.jpg").arg(index), QString(), 64000, ToxFile::RECEIVING);
        file.resumeFileId = Air::Album::makeTag(tag);
        cells[index].here = true;
        cells[index].file = file;
    }
    auto* const grid = new AirAlbumGrid(*core->getCoreFile(), *settings, style, messages);
    grid->setConversation(false, QStringLiteral("Amina"), true);
    grid->setAlbum(cells, QStringLiteral("At the sea"));
    const ChatMessage::Ptr line =
        ChatMessage::createAlbumMessage(amina(), grid, fiveOClock, Air::EntryMarks{},
                                        QString(), *documents, *smileys, *settings, style);
    for (int column = 0; column < line->getColumnCount(); ++column) {
        line->getContent(column)->visibilityChanged(true);
    }
    line->layout(560, QPointF(0, 0));
    QCoreApplication::processEvents();

    auto* const proxy = qobject_cast<ChatLineContentProxy*>(line->getContent(1));
    QVERIFY(proxy);
    QCOMPARE(proxy->getWidget(), grid);
    // KHANDAQ (task 14): as wide as the bubble of the chat may be, at most gridWidth.
    const int width = grid->width();
    QVERIFY(width > 240 && width <= AirAlbumGrid::gridWidth);
    int height = 0;
    const QVector<QRect> drawn = Air::Album::drawnCells(3, width, false, &height);
    QVERIFY(grid->heightForWidth(width) > height);
    QCOMPARE(grid->caption(), QStringLiteral("At the sea"));

    const QList<FileTransferWidget*> entries = grid->findChildren<FileTransferWidget*>();
    QCOMPARE(entries.size(), 2);
    for (FileTransferWidget* const entry : entries) {
        const int index = entry->file().fileName == QStringLiteral("sea 0.jpg") ? 0 : 2;
        QCOMPARE(entry->geometry(), drawn.at(index));
        // A cell shows no line of a file: its state is drawn over its square.
        const QWidget* const button = actionOf(*entry, Air::FileAction::Accept);
        QVERIFY(!button || !button->isVisibleTo(entry));
        QVERIFY(entry->offeredActions().contains(Air::FileAction::Accept));
        QVERIFY(entry->asksWhereToSave());
    }
    QVERIFY(grid->offersAccept());
    QVERIFY(grid->pathsHere().isEmpty());

    // In Arabic the grid is mirrored, x becoming 600 - x - w.
    grid->setLayoutDirection(Qt::RightToLeft);
    QCoreApplication::processEvents();
    const QVector<QRect> mirrored = Air::Album::drawnCells(3, width, true, &height);
    const int start = qMax(0, grid->width() - width);
    for (FileTransferWidget* const entry : entries) {
        const int index = entry->file().fileName == QStringLiteral("sea 0.jpg") ? 0 : 2;
        QCOMPARE(entry->geometry(), mirrored.at(index).translated(start, 0));
    }

    // The item that was missing came: three cells, and the same entries for the two before.
    Air::Album::Tag middle = shape;
    middle.index = 1;
    ToxFile file(11, 0, QStringLiteral("sea 1.jpg"), QString(), 64000, ToxFile::RECEIVING);
    file.resumeFileId = Air::Album::makeTag(middle);
    cells[1].here = true;
    cells[1].file = file;
    grid->setAlbum(cells, QString());
    QCoreApplication::processEvents();
    const QList<FileTransferWidget*> after = grid->findChildren<FileTransferWidget*>();
    QCOMPARE(after.size(), 3);
    for (FileTransferWidget* const entry : entries) {
        QVERIFY(after.contains(entry));
    }
    QCOMPARE(grid->heightForWidth(width), height);
}

/**
 * @brief KHANDAQ (task 14, 03.12.2026, DESIGN-media-albums.md 1.2, 2.5): over the bottom of its
 * grid an album of ours says how many of its items went and the share of their bytes while it goes,
 * then how many were not sent; one that comes says how many came. In a group an item of ours that
 * failed is sent again alone, under its id, from its cell or from the menu of the album
 * (groupFileSentAgain); one the person cancelled stays given to nobody, as it is everywhere else.
 */
void TestFileTransferWidget::anAlbumSaysItsProgressAndSendsAgainWhatFailed()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    Air::Album::Tag shape;
    shape.albumId = QByteArray(Air::Album::albumIdBytes, '\x45');
    shape.count = 3;
    QVector<AirAlbumGrid::Cell> cells(3);
    for (const int index : {0, 1, 2}) {
        Air::Album::Tag tag = shape;
        tag.index = index;
        const QString path = dir.filePath(QStringLiteral("dune %1.jpg").arg(index));
        QFile written(path);
        QVERIFY(written.open(QIODevice::WriteOnly));
        written.write(QByteArray(64000, 'd'));
        written.close();
        ToxFile file(static_cast<uint32_t>(60 + index), 0, QFileInfo(path).fileName(), path, 64000,
                     ToxFile::SENDING);
        file.resumeFileId = Air::Album::makeTag(tag);
        cells[index].here = true;
        cells[index].file = file;
    }
    // One went, one is half way, one waits for its turn: 1 of 3, and 96000 of 192000 bytes.
    cells[0].file.status = ToxFile::FINISHED;
    cells[0].file.progress.addSample(64000);
    cells[1].file.status = ToxFile::TRANSMITTING;
    cells[1].file.progress.addSample(32000);
    cells[2].file.status = ToxFile::INITIALIZING;
    const std::unique_ptr<AirAlbumGrid> grid(
        new AirAlbumGrid(*core->getCoreFile(), *settings, style, messages));
    grid->setConversation(true, QStringLiteral("Khandaq Community"), true);
    grid->setAlbum(cells, QString());
    QCOMPARE(grid->progressText(), QStringLiteral("Sending: 1 of 3, 50%"));
    QVERIFY(!grid->offersSendAgain());

    // Nothing goes any more and one failed: it says so, and only that one goes again.
    cells[1].file.status = ToxFile::BROKEN;
    cells[2].file.status = ToxFile::FINISHED;
    grid->setAlbum(cells, QString());
    QCOMPARE(grid->progressText(), QStringLiteral("Not sent: 1"));
    QVERIFY(grid->offersSendAgain());
    QVector<QByteArray> again;
    connect(grid.get(), &AirAlbumGrid::groupFileSentAgain, this,
            [&again](const ToxFile& file) { again.append(file.resumeFileId); });
    QVERIFY(grid->sendAgainAll());
    QCOMPARE(again, QVector<QByteArray>{cells[1].file.resumeFileId});

    // A tap on its cell does the same.
    FileTransferWidget* failed = nullptr;
    for (FileTransferWidget* const entry : grid->findChildren<FileTransferWidget*>()) {
        if (entry->file().resumeFileId == cells[1].file.resumeFileId) {
            failed = entry;
        }
    }
    QVERIFY(failed);
    QCOMPARE(failed->offeredActions(), QVector<Air::FileAction>{Air::FileAction::SendAgain});
    failed->perform(Air::FileAction::SendAgain);
    QCOMPARE(again.size(), 2);
    QCOMPARE(again.last(), cells[1].file.resumeFileId);

    // Once it goes again the offer ends; one cancelled offers nothing, and all of it went says
    // nothing.
    cells[1].file.status = ToxFile::TRANSMITTING;
    grid->setAlbum(cells, QString());
    QVERIFY(!grid->offersSendAgain());
    QCOMPARE(grid->progressText(), QStringLiteral("Sending: 2 of 3, 83%"));
    cells[1].file.status = ToxFile::CANCELED;
    grid->setAlbum(cells, QString());
    QVERIFY(!grid->offersSendAgain());
    QVERIFY(!grid->sendAgainAll());
    QCOMPARE(grid->progressText(), QStringLiteral("Not sent: 1"));
    cells[1].file.status = ToxFile::FINISHED;
    grid->setAlbum(cells, QString());
    QVERIFY(grid->progressText().isEmpty());

    // One that comes, an item of it not here yet: how many came while any of it moves.
    QVector<AirAlbumGrid::Cell> coming = cells;
    for (AirAlbumGrid::Cell& cell : coming) {
        cell.file.direction = ToxFile::RECEIVING;
    }
    coming[1].file.status = ToxFile::TRANSMITTING;
    coming[2].here = false;
    const std::unique_ptr<AirAlbumGrid> theirs(
        new AirAlbumGrid(*core->getCoreFile(), *settings, style, messages));
    theirs->setConversation(true, QStringLiteral("Khandaq Community"), true);
    theirs->setAlbum(coming, QString());
    QCOMPARE(theirs->progressText(), QStringLiteral("Received: 1 of 3"));
    coming[1].file.status = ToxFile::INITIALIZING;
    theirs->setAlbum(coming, QString());
    QVERIFY(theirs->progressText().isEmpty());
}

/**
 * KHANDAQ (task 14, part 2, 03.12.2026, DESIGN-media-albums.md 4.3): while a cell has no picture
 * yet the grid is that of the number of items; once the last picture is here it is laid out by
 * the shapes of all of them, read from the pictures themselves, and the grid says its new height.
 */
void TestFileTransferWidget::anAlbumIsLaidOutByShapesOnceEveryPictureIsHere()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    Air::Album::Tag shape;
    shape.albumId = QByteArray(Air::Album::albumIdBytes, '\x26');
    shape.count = 3;
    // The third is larger than the picture a cell reads of it, whose size would round its shape
    // to 1000: the shape is that of the photo, 1001.
    const QSize sizes[] = {QSize(300, 200), QSize(200, 300), QSize(2001, 2000)};
    QVector<AirAlbumGrid::Cell> cells(3);
    for (int index = 0; index < shape.count; ++index) {
        const QString path = dir.filePath(QStringLiteral("dune %1.png").arg(index));
        QVERIFY(writePhoto(path, sizes[index], QColor(0x30, 0x70, 0xb0)));
        Air::Album::Tag tag = shape;
        tag.index = index;
        ToxFile file(static_cast<uint32_t>(60 + index), 0, QFileInfo(path).fileName(), path,
                     static_cast<uint64_t>(QFileInfo(path).size()), ToxFile::RECEIVING);
        file.status = ToxFile::FINISHED;
        file.resumeFileId = Air::Album::makeTag(tag);
        cells[index].file = file;
        cells[index].here = index < 2;
    }
    AirAlbumGrid grid(*core->getCoreFile(), *settings, style, messages);
    grid.setConversation(false, QStringLiteral("Amina"), true);
    grid.setAlbum(cells, QString());
    const int width = 400;
    grid.resize(width, grid.heightForWidth(width));
    grid.show();
    QVERIFY(QTest::qWaitForWindowExposed(&grid));
    // What the entry of an item shows, nothing for none: no pointer that may be null is followed.
    const auto cellAt = [&grid](int index, QSize* shown) -> QRect {
        const QString name = QStringLiteral("dune %1.png").arg(index);
        for (const FileTransferWidget* const entry : grid.findChildren<FileTransferWidget*>()) {
            if (entry->file().fileName == name && entry->isVisibleTo(&grid)) {
                if (shown) {
                    *shown = entry->pictureShape();
                }
                return entry->geometry();
            }
        }
        return QRect();
    };
    const auto shapeAt = [&cellAt](int index) -> QSize {
        QSize shown;
        cellAt(index, &shown);
        return shown;
    };

    // Two of three pictures: the grid of three, a big square and two small ones.
    QTRY_COMPARE(shapeAt(0), QSize(300, 200));
    QTRY_COMPARE(shapeAt(1), QSize(200, 300));
    QVERIFY(grid.cellShapes().isEmpty());
    int height = 0;
    const QVector<QRect> squares = Air::Album::drawnCells(3, width, false, &height);
    QCOMPARE(cellAt(0, nullptr), squares.at(0));
    QCOMPARE(cellAt(1, nullptr), squares.at(1));
    QCOMPARE(grid.heightForWidth(width), height);

    // The third came: one row of the landscape alone, then the portrait beside the square.
    QSignalSpy grew(&grid, &AirAlbumGrid::heightChanged);
    cells[2].here = true;
    grid.setAlbum(cells, QString());
    QTRY_COMPARE(grid.cellShapes(), (QVector<int>{1500, 667, 1001}));
    const QVector<QRect> shaped =
        Air::Album::drawnShapedCells({1500, 667, 1001}, width, false, &height);
    for (int index = 0; index < shape.count; ++index) {
        QCOMPARE(cellAt(index, nullptr), shaped.at(index));
    }
    QCOMPARE(shaped.at(0).width(), width);
    QVERIFY(shaped.at(1).width() < shaped.at(2).width());
    QCOMPARE(grid.heightForWidth(width), height);
    QVERIFY(!grew.isEmpty());
}

/**
 * KHANDAQ (MED-05, 14.12.2026): a voice note that is here says its length before its entry is
 * ever drawn: the read of its MP4 header starts with the entry, not with its first paint. One
 * above the view after a start said "--:--" to a screen reader. Of theirs once it came, and of
 * ours waiting in a group's queue, its file on this computer.
 */
void TestFileTransferWidget::aVoiceNoteSaysItsLengthBeforeItIsDrawn()
{
    if (!AirVoiceEncoder::canEncode()) {
        QSKIP("This FFmpeg cannot write a voice note");
    }
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    constexpr double pi = 3.14159265358979323846;
    std::vector<int16_t> tone(48000 * 3);
    for (size_t index = 0; index < tone.size(); ++index) {
        const double time = static_cast<double>(index) / 48000.0;
        tone[index] = static_cast<int16_t>(6000.0 * std::sin(2.0 * pi * 220.0 * time));
    }
    const QString theirsName = QStringLiteral("voice_0A0B0C0D.file.m4a");
    const QString oursName = QStringLiteral("voice_1A1B1C1D.file.m4a");
    QVERIFY(AirVoiceEncoder::encode(tone, 48000, dir.filePath(theirsName)));
    QVERIFY(QFile::copy(dir.filePath(theirsName), dir.filePath(oursName)));
    const qint64 size = QFileInfo(dir.filePath(theirsName)).size();
    ToxFile theirs(11, 0, theirsName, dir.filePath(theirsName), static_cast<uint64_t>(size),
                   ToxFile::RECEIVING);
    theirs.status = ToxFile::FINISHED;
    ToxFile ours(12, 0, oursName, dir.filePath(oursName), static_cast<uint64_t>(size),
                 ToxFile::SENDING);
    ours.status = ToxFile::PAUSED;
    const QString length = AirStrings::durationText(3);
    for (const ToxFile& file : {theirs, ours}) {
        const ChatMessage::Ptr line = entryOf(file);
        FileTransferWidget* const card = cardOf(*line);
        AirVoiceNote* const note = card ? card->findChild<AirVoiceNote*>() : nullptr;
        if (!card || !note) {
            QFAIL("The voice note has no entry with a player");
        }
        // Never drawn: in no view, and no grab, as one above the view of a transcript.
        QTRY_VERIFY2_WITH_TIMEOUT(note->spokenText().contains(length),
                                  qPrintable(note->spokenText()), 5000);
        QVERIFY2(!note->spokenText().contains(QStringLiteral("--:--")),
                 qPrintable(note->spokenText()));
        QVERIFY2(card->accessibleName().contains(length), qPrintable(card->accessibleName()));
    }
}

/**
 * @brief KHANDAQ (media seek, 30.11.2026): an audio file that is here plays in its entry, under the
 * line with its name, with the player and the knob of voice notes: before, the desktop showed
 * only the line and the bar of the transfer, and handed the file to the system's player. Its
 * length comes with the read of the file; until then it says "--:--". One on its way, or one this
 * build cannot read, stays the line of a file.
 */
void TestFileTransferWidget::anAudioFileThatIsHerePlaysUnderItsLine()
{
    if (!AirVoiceEncoder::canEncode()
        || !AirVoiceDecoder::canReadAudioFile(QStringLiteral("a.m4a"))) {
        QSKIP("This FFmpeg cannot write or read an M4A file");
    }
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("Lecture.m4a"));
    constexpr double pi = 3.14159265358979323846;
    std::vector<int16_t> tone(48000 * 75);
    for (size_t index = 0; index < tone.size(); ++index) {
        const double time = static_cast<double>(index) / 48000.0;
        tone[index] = static_cast<int16_t>(6000.0 * std::sin(2.0 * pi * 330.0 * time));
    }
    QVERIFY(AirVoiceEncoder::encode(tone, 48000, path));
    ToxFile file(5, 0, QStringLiteral("Lecture.m4a"), path,
                 static_cast<uint64_t>(QFileInfo(path).size()), ToxFile::RECEIVING);
    file.status = ToxFile::FINISHED;

    const ChatMessage::Ptr line = entryOf(file);
    FileTransferWidget* const card = cardOf(*line);
    AirVoiceNote* const player = card ? card->findChild<AirVoiceNote*>() : nullptr;
    if (!card || !player) {
        QFAIL("The audio file has no entry with a player");
    }
    QVERIFY(player->isVisibleTo(card));
    QVERIFY(player->spokenText().startsWith(QStringLiteral("Lecture.m4a, ")));
    // Its line, with its name, stays above it, with Open and Show in folder.
    QVERIFY(player->y() > 0);
    QVERIFY(actionOf(*card, Air::FileAction::Open));
    // Drawn, the file is read and its length shows.
    card->grab();
    QTRY_COMPARE_WITH_TIMEOUT(player->spokenText(), QStringLiteral("Lecture.m4a, 1:15"), 5000);

    // One on its way is the line of a file, with its bar.
    const QString talk = QStringLiteral("Talk.m4a");
    ToxFile coming(6, 0, talk, dir.filePath(talk), 900000, ToxFile::RECEIVING);
    coming.status = ToxFile::TRANSMITTING;
    const ChatMessage::Ptr comingLine = entryOf(coming);
    FileTransferWidget* const comingCard = cardOf(*comingLine);
    AirVoiceNote* const comingPlayer =
        comingCard ? comingCard->findChild<AirVoiceNote*>() : nullptr;
    QVERIFY(comingPlayer);
    QVERIFY(!comingPlayer->isVisibleTo(comingCard));

    // One this build reads nothing of, as an MP3 where FFmpeg has no MP3, is the line of a file
    // that opens in the system's player.
    const QString song = QStringLiteral("Song.mp3");
    ToxFile other(7, 0, song, dir.filePath(song), 4000, ToxFile::RECEIVING);
    other.status = ToxFile::FINISHED;
    const ChatMessage::Ptr otherLine = entryOf(other);
    FileTransferWidget* const otherCard = cardOf(*otherLine);
    AirVoiceNote* const otherPlayer = otherCard ? otherCard->findChild<AirVoiceNote*>() : nullptr;
    QVERIFY(otherPlayer);
    QCOMPARE(otherPlayer->isVisibleTo(otherCard), AirVoiceDecoder::canReadAudioFile(song));
}

/**
 * @brief KHANDAQ (names, 01.12.2026): the square of an item of an album names its file as text, as
 * the line of a file does: a name that looks like markup loads no image and shows as it is
 * (NAMES.md §6.1).
 */
void TestFileTransferWidget::anAlbumCellNamesItsFileAsText()
{
    Air::Album::Tag shape;
    shape.albumId = QByteArray(Air::Album::albumIdBytes, '\x31');
    shape.count = 2;
    const QString markup = QStringLiteral("<img src=x.png><b>sea.jpg");
    QVector<AirAlbumGrid::Cell> cells(2);
    for (const int index : {0, 1}) {
        Air::Album::Tag tag = shape;
        tag.index = index;
        ToxFile file(static_cast<uint32_t>(20 + index), 0,
                     index == 0 ? markup : QStringLiteral("dunes.jpg"), QString(), 64000,
                     ToxFile::RECEIVING);
        file.resumeFileId = Air::Album::makeTag(tag);
        cells[index].here = true;
        cells[index].file = file;
    }
    auto* const grid = new AirAlbumGrid(*core->getCoreFile(), *settings, style, messages);
    grid->setConversation(false, QStringLiteral("Amina"), true);
    grid->setAlbum(cells, QString());
    const ChatMessage::Ptr line =
        ChatMessage::createAlbumMessage(amina(), grid, fiveOClock, Air::EntryMarks{}, QString(),
                                        *documents, *smileys, *settings, style);
    for (int column = 0; column < line->getColumnCount(); ++column) {
        line->getContent(column)->visibilityChanged(true);
    }
    line->layout(560, QPointF(0, 0));
    QCoreApplication::processEvents();

    QStringList tips;
    for (const QWidget* const part : grid->findChildren<QWidget*>()) {
        if (!part->toolTip().isEmpty()) {
            tips.append(part->toolTip());
        }
    }
    bool named = false;
    for (const QString& tip : tips) {
        QVERIFY2(!tip.contains(QStringLiteral("<img")) && !tip.contains(QStringLiteral("<b>")),
                 qPrintable(tip));
        named = named || tip.contains(QStringLiteral("&lt;img src=x.png&gt;&lt;b&gt;sea.jpg"));
    }
    QVERIFY2(named, qPrintable(tips.join(QLatin1Char('|'))));
}

/**
 * @brief KHANDAQ (names, 01.12.2026): an entry names its file display-safe however the name was
 * kept, as an entry of history from before the rules keeps it: a right-to-left override in it
 * turns nothing around, in the line of a file or in the player of an audio file (NAMES.md §8).
 */
void TestFileTransferWidget::aFileKeptUncleanedShowsItsNameCleaned()
{
    const QChar rightToLeft(0x202E);
    ToxFile invoice(8, 0, QStringLiteral("invoice") + rightToLeft + QStringLiteral("fdp.exe"),
                    QString(), 4000, ToxFile::RECEIVING);
    const ChatMessage::Ptr invoiceLine = entryOf(invoice);
    FileTransferWidget* const invoiceCard = cardOf(*invoiceLine);
    QVERIFY(invoiceCard);
    QVERIFY2(invoiceCard->accessibleName().startsWith(QStringLiteral("invoicefdp.exe, ")),
             qPrintable(invoiceCard->accessibleName()));

    if (!AirVoiceEncoder::canEncode()
        || !AirVoiceDecoder::canReadAudioFile(QStringLiteral("a.m4a"))) {
        QSKIP("This FFmpeg cannot write or read an M4A file");
    }
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("Lecture.m4a"));
    std::vector<int16_t> silence(48000 * 2);
    QVERIFY(AirVoiceEncoder::encode(silence, 48000, path));
    ToxFile lecture(9, 0, QStringLiteral("Lec") + rightToLeft + QStringLiteral("ture.m4a"), path,
                    static_cast<uint64_t>(QFileInfo(path).size()), ToxFile::RECEIVING);
    lecture.status = ToxFile::FINISHED;
    const ChatMessage::Ptr line = entryOf(lecture);
    FileTransferWidget* const card = cardOf(*line);
    AirVoiceNote* const player = card ? card->findChild<AirVoiceNote*>() : nullptr;
    if (!card || !player) {
        QFAIL("The audio file has no entry with a player");
    }
    QVERIFY(player->isVisibleTo(card));
    QVERIFY2(player->spokenText().startsWith(QStringLiteral("Lecture.m4a, ")),
             qPrintable(player->spokenText()));
    QVERIFY(!card->accessibleName().contains(rightToLeft));
}

/**
 * @brief KHANDAQ (task 14): Send again on a file of ours that grew over the limit since it went does
 * not offer it again: it was offered past every check of a first send. It says why with its name,
 * its size and the limit (AirStrings::fileTooLargeText), as a first send does.
 */
void TestFileTransferWidget::aFileGrownOverTheLimitIsNotSentAgain()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("backup.zip"));
    {
        QFile big(path);
        QVERIFY(big.open(QIODevice::WriteOnly));
        // One byte over the cap, sparse: it takes no room on the disk.
        QVERIFY(big.resize(static_cast<qint64>(KHANDAQ_MAX_FILE_TRANSFER_BYTES) + 1));
    }
    ToxFile file(8, 0, QStringLiteral("backup.zip"), path, 52000, ToxFile::SENDING);
    file.status = ToxFile::CANCELED;
    const ChatMessage::Ptr line = entryOf(file);
    FileTransferWidget* const card = cardOf(*line);
    if (!card) {
        QFAIL("The file has no entry");
    }
    // The entry reads its file off the window's thread before it offers Send again.
    QTRY_VERIFY(actionOf(*card, Air::FileAction::SendAgain));
    auto* const again = qobject_cast<QAbstractButton*>(actionOf(*card, Air::FileAction::SendAgain));
    QVERIFY(again);
    again->click();
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
    // Not offered again: a file that went again would no longer offer Send again.
    QVERIFY(card->offeredActions().contains(Air::FileAction::SendAgain));

    // A group file of ours that failed: it does not go to the window either, which refused it as if
    // the group were not connected. KHANDAQ (task 14): a group takes 200 MB while v2 sending is off,
    // so one of 300 MB, which a person takes, stays too.
    {
        QFile grown(path);
        QVERIFY(grown.resize(300000000));
    }
    ToxFile groupFile(9, 0, QStringLiteral("backup.zip"), path, 52000, ToxFile::SENDING);
    groupFile.status = ToxFile::BROKEN;
    groupFile.resumeFileId = QByteArray(32, '\x07');
    const ChatMessage::Ptr groupLine = entryOf(groupFile);
    FileTransferWidget* const groupCard = cardOf(*groupLine);
    if (!groupCard) {
        QFAIL("The group file has no entry");
    }
    groupCard->setConversation(true, QStringLiteral("Khandaq Community"), true);
    QTRY_VERIFY(actionOf(*groupCard, Air::FileAction::SendAgain));
    QSignalSpy queued(groupCard, &FileTransferWidget::groupFileSentAgain);
    groupCard->perform(Air::FileAction::SendAgain);
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
    QCOMPARE(queued.count(), 0);
    QVERIFY(QFile::remove(path));
}

/**
 * @brief KHANDAQ (inbox #137, 04.12.2026): a picture a new member got as a preview says so to a
 * screen reader, after its name and its state (docs/DESIGN-history-new-members.md, rule 31), as an
 * entry and as a cell of an album; once its full picture took its place it says so no more.
 */
void TestFileTransferWidget::aPreviewSaysSoToAScreenReader()
{
    const QString words = AirStrings::text(AirStrings::Text::HistoryPreviewOnly);
    const QString joined = AirStrings::text(AirStrings::Text::FileNameAndSize);
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("dunes.png"));
    QVERIFY(writePhoto(path, QSize(320, 200), QColor(0xd0, 0x90, 0x20)));
    ToxFile file(7, 0, QStringLiteral("dunes.png"), path,
                 static_cast<uint64_t>(QFileInfo(path).size()), ToxFile::RECEIVING);
    file.status = ToxFile::FINISHED;
    file.resumeFileId = QByteArray(32, '\x51');
    const ChatMessage::Ptr line = entryOf(file);
    FileTransferWidget* const card = cardOf(*line);
    if (!card) {
        QFAIL("The picture has no entry");
    }
    card->setConversation(true, QStringLiteral("Study circle"), true);
    QVERIFY(!card->isPreviewOnly());
    const QString plain = card->accessibleName();
    QVERIFY2(!plain.isEmpty() && !plain.contains(words), qPrintable(plain));
    card->setPreviewOnly(true);
    QVERIFY(card->isPreviewOnly());
    QCOMPARE(card->accessibleName(), joined.arg(plain, words));
    card->setPreviewOnly(false);
    QCOMPARE(card->accessibleName(), plain);

    // In an album: the cell that is a preview, and only it; then the other one.
    Air::Album::Tag shape;
    shape.albumId = QByteArray(Air::Album::albumIdBytes, '\x44');
    shape.count = 2;
    QVector<AirAlbumGrid::Cell> cells(2);
    for (const int index : {0, 1}) {
        Air::Album::Tag tag = shape;
        tag.index = index;
        ToxFile item(static_cast<uint32_t>(40 + index), 0, QStringLiteral("dunes %1.png").arg(index),
                     path, static_cast<uint64_t>(QFileInfo(path).size()), ToxFile::RECEIVING);
        item.status = ToxFile::FINISHED;
        item.resumeFileId = Air::Album::makeTag(tag);
        cells[index].here = true;
        cells[index].file = item;
    }
    cells[0].previewOnly = true;
    auto* const grid = new AirAlbumGrid(*core->getCoreFile(), *settings, style, messages);
    grid->setConversation(true, QStringLiteral("Study circle"), true);
    grid->setAlbum(cells, QString());
    const ChatMessage::Ptr album =
        ChatMessage::createAlbumMessage(amina(), grid, fiveOClock, Air::EntryMarks{},
                                        QString(), *documents, *smileys, *settings, style);
    for (int column = 0; column < album->getColumnCount(); ++column) {
        album->getContent(column)->visibilityChanged(true);
    }
    album->layout(560, QPointF(0, 0));
    QCoreApplication::processEvents();
    const auto cellOf = [grid](uint32_t number) -> FileTransferWidget* {
        for (FileTransferWidget* const entry : grid->findChildren<FileTransferWidget*>()) {
            if (entry->file().fileNum == number) {
                return entry;
            }
        }
        return nullptr;
    };
    FileTransferWidget* const first = cellOf(40);
    FileTransferWidget* const second = cellOf(41);
    if (!first || !second) {
        QFAIL("The album has no cell of each item");
    }
    QVERIFY(first->isPreviewOnly() && !second->isPreviewOnly());
    QVERIFY2(first->accessibleName().endsWith(QStringLiteral(", ") + words),
             qPrintable(first->accessibleName()));
    QVERIFY2(!second->accessibleName().contains(words), qPrintable(second->accessibleName()));
    cells[0].previewOnly = false;
    cells[1].previewOnly = true;
    grid->setAlbum(cells, QString());
    QCOMPARE(cellOf(40), first);
    QVERIFY2(!first->accessibleName().contains(words), qPrintable(first->accessibleName()));
    QVERIFY2(second->accessibleName().endsWith(QStringLiteral(", ") + words),
             qPrintable(second->accessibleName()));
}

void TestFileTransferWidget::aFileUnderWayIsDrawnTwiceASecondAndByItsClockOnlyOnScreen()
{
    // KHANDAQ (task 14, desktop part 2, docs/LARGE-FILES.md section 6).
    ToxFile theirs(8, 0, QStringLiteral("course.zip"), QString(), 1000000, ToxFile::RECEIVING);
    theirs.resumeFileId = QByteArray(32, '\x62');
    theirs.status = ToxFile::TRANSMITTING;
    theirs.progress.addSample(100000, QTime::currentTime());
    const ChatMessage::Ptr line = entryOf(theirs);
    FileTransferWidget* const card = cardOf(*line);
    if (!card) {
        QFAIL("The file has no entry");
    }
    const QLabel* const note = card->findChild<QLabel*>(QStringLiteral("fileNote"));
    QVERIFY(note);
    card->onFileTransferUpdate(theirs);
    QVERIFY2(note->text().contains(QStringLiteral("900 KB left")), qPrintable(note->text()));

    // More bytes at once: its words wait for half a second, then go on.
    theirs.progress.addSample(500000, QTime::currentTime());
    card->onFileTransferUpdate(theirs);
    QVERIFY2(note->text().contains(QStringLiteral("900 KB left")), qPrintable(note->text()));
    QTest::qWait(static_cast<int>(Air::LargeFiles::EntryRedraw::bytesEveryMs) + 50);
    theirs.progress.addSample(600000, QTime::currentTime());
    card->onFileTransferUpdate(theirs);
    QVERIFY2(note->text().contains(QStringLiteral("400 KB left")), qPrintable(note->text()));

    // On screen (entryOf) its clock runs; off screen, nothing does; back, it runs again.
    QVERIFY(card->redrawsByItself());
    line->getContent(1)->visibilityChanged(false);
    QVERIFY(!card->redrawsByItself());
    line->getContent(1)->visibilityChanged(true);
    QVERIFY(card->redrawsByItself());
    // A file that does not move has no clock, on screen too.
    theirs.status = ToxFile::FINISHED;
    card->onFileTransferUpdate(theirs);
    QVERIFY(!card->redrawsByItself());
}

int main(int argc, char* argv[])
{
    // The entries need a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // The entries need a Settings, which reads and writes the settings of the home folder: the
    // test gets a home of its own, which goes with it.
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    AirStyle::installFonts();
    TestFileTransferWidget test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "filetransferwidget_test.moc"
