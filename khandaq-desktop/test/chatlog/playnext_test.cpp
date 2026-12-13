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

// KHANDAQ (task 29, docs/PLAY-NEXT.md section 12): voice notes and circles that play one after
// another, on the desktop's own path: a transcript of its log, the two players, their ends, and what
// takes the person away. The voice notes are tones the test writes (AirVoiceEncoder), the circle the
// fixture of two seconds of generated colours and a tone; nothing touches the sound of the computer:
// the sound goes to an output that drops it.

#include "audio/iaudiocontrol.h"
#include "audio/iaudiosink.h"
#include "audio/iaudiosource.h"
#include "src/chatlog/chatlinecontentproxy.h"
#include "src/chatlog/chatmessage.h"
#include "src/chatlog/chatwidget.h"
#include "src/chatlog/content/aircircletile.h"
#include "src/chatlog/content/filetransferwidget.h"
#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/core/toxfile.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/airplaynext.h"
#include "src/model/air/airvideoframe.h"
#include "src/model/air/airvideomessage.h"
#include "src/model/air/airvoicedecoder.h"
#include "src/model/air/airvoiceencoder.h"
#include "src/model/friend.h"
#include "src/model/message.h"
#include "src/model/sessionchatlog.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/widget/air/aircircleplayer.h"
#include "src/widget/air/airmediaparts.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoresettings.h"

#include <QAbstractButton>
#include <QApplication>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QFileInfo>
#include <QLabel>
#include <QScrollBar>
#include <QSet>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <cmath>
#include <memory>
#include <vector>

/** An output that plays nothing; one of them can be told its device went. */
class DroppedSink : public QObject, public IAudioSink
{
    Q_OBJECT
public:
    DroppedSink()
    {
        made.append(this);
    }
    ~DroppedSink() override
    {
        made.removeAll(this);
    }

    void playAudioBuffer(const int16_t*, int, unsigned, int) const override {}
    void playMono16Sound(const IAudioSink::Sound&, const QString&) override {}
    void startLoop() override {}
    void stopLoop() override {}
    operator bool() const override
    {
        return true;
    }

    /** As OpenAL does to its sinks when another device is chosen (OpenAL::reinitOutput). */
    void kill()
    {
        emit invalidated();
    }

    SIGNAL_IMPL(DroppedSink, finishedPlaying, void)
    SIGNAL_IMPL(DroppedSink, invalidated, void)

    static QList<DroppedSink*> made;
};

QList<DroppedSink*> DroppedSink::made;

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

class DroppedAudio : public IAudioControl
{
public:
    ~DroppedAudio() override;

    void setOutputVolume(qreal) override {}
    qreal maxOutputVolume() const override
    {
        return 1;
    }
    qreal minOutputVolume() const override
    {
        return 0;
    }
    qreal minInputGain() const override
    {
        return 0;
    }
    qreal maxInputGain() const override
    {
        return 0;
    }
    qreal inputGain() const override
    {
        return 0;
    }
    void setInputGain(qreal) override {}
    qreal minInputThreshold() const override
    {
        return 0;
    }
    qreal maxInputThreshold() const override
    {
        return 0;
    }
    qreal getInputThreshold() const override
    {
        return 0;
    }
    void setInputThreshold(qreal) override {}
    void reinitInput(const QString&) override {}
    bool reinitOutput(const QString&) override
    {
        return true;
    }
    bool isOutputReady() const override
    {
        return true;
    }
    QStringList outDeviceNames() override
    {
        return QStringList();
    }
    QStringList inDeviceNames() override
    {
        return QStringList();
    }
    std::unique_ptr<IAudioSink> makeSink() override
    {
        return std::unique_ptr<IAudioSink>(new DroppedSink);
    }
    std::unique_ptr<IAudioSink> makeCallSink() override
    {
        return std::unique_ptr<IAudioSink>(new DroppedSink);
    }
    std::unique_ptr<IAudioSource> makeSource() override
    {
        return std::unique_ptr<IAudioSource>();
    }
};

DroppedAudio::~DroppedAudio() = default;

/** The circle fixture: 480 square, two seconds, a 440 Hz tone. */
const QString fixture = QStringLiteral(":/videos/circle-two-seconds.mp4");
constexpr qint64 fixtureMs = 2000;
/** The voice notes the test writes: 900 ms of a tone. */
constexpr int noteMs = 900;
/** Longer than a note at 1x takes, with the player's tick of 200 ms. */
constexpr int noteEndsMs = 3000;

/**
 * What a screen reader is told as the next one starts: the name of the label the transcript raises
 * QAccessible::Alert for (no platform of accessibility runs offscreen to hear the event itself);
 * empty while it has said nothing. The label shows nothing: no text, a pixel at most.
 */
QString saidBy(const ChatWidget& view)
{
    const QLabel* const words = view.findChild<QLabel*>(QStringLiteral("playNextWords"));
    if (!words) {
        return QString();
    }
    if (!words->text().isEmpty() || words->width() > 1 || words->height() > 1) {
        return QStringLiteral("shown");
    }
    return words->accessibleName();
}

/** The marks of circles played, as the local store keeps them, here in memory. */
QSet<QByteArray>& playedIds()
{
    static QSet<QByteArray> ids;
    return ids;
}

FileTransferWidget* cardOf(const ChatLine& line)
{
    const auto* const proxy = qobject_cast<ChatLineContentProxy*>(line.getContent(1));
    return proxy ? qobject_cast<FileTransferWidget*>(proxy->getWidget()) : nullptr;
}

QDateTime timeOf(int minute)
{
    return QDateTime(QDate(2026, 12, 10), QTime(10, 0)).addSecs(minute * 60);
}

/**
 * KHANDAQ (13.12.2026): the players let go of the file at path, which a case before played and
 * this one writes again: a read of a note or a circle that a case left under way holds it open as
 * it ends, and Windows removes no file that is open.
 */
void letGoOf(const QString& path)
{
    AirVoicePlayer::instance().release(path);
    AirCirclePlayer::instance().release(path);
}
} // namespace

class TestPlayNext : public QObject
{
    Q_OBJECT
public:
    explicit TestPlayNext(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void cleanupTestCase();
    void init();
    void cleanup();

    void theNextVoiceNoteThenACircleThenAVoiceNoteStartByThemselves();
    void aNoteAboveIsNeverPlayedAndAnAudioFileIsPassedOver();
    void aPauseEndsTheChain();
    void aSeekByHandToTheEndEndsTheChain();
    void leavingTheChatEndsTheChainAndTheNotePlaysOn();
    void minimisingLeavesACircleWithSoundPlayingAndEndsTheChain();
    void aCallOrARecordingEndsTheChain();
    void aNextOneThatComesIsWaitedForAndOneThatWaitsForATapEndsIt();
    void theLogFollowsOnlyWhenTheOneThatEndedWasSeen();
    void aCircleOffTheScreenEndsTheChain();
    void theKeyboardFocusMovesWithIt();
    void theOutputGonePausesAndEndsTheChain();
    void aPieceThatCannotBeReadIsNoEnd();
    void aNoteOfOursPlaysWhileItGoes();

private:
    struct Entry
    {
        enum class What
        {
            Voice,
            Circle,
            Audio,
            Text,
        };
        // Not explicit: a list of entries is written {What::Voice}, {What::Voice, true}.
        Entry(What what_ = What::Text, bool ours_ = false,
              ToxFile::FileStatus status_ = ToxFile::FINISHED)
            : what{what_}
            , ours{ours_}
            , status{status_}
        {
        }

        What what;
        bool ours;
        ToxFile::FileStatus status;
    };
    /** The transcript of a chat with Amina holding entries, in a window of its own, shown. */
    void open(const QVector<Entry>& entries, int height = 900);
    /** The path of the entry at index, as the test made it. */
    QString pathOf(int index) const
    {
        return paths.value(index);
    }
    /** The entry of the file at path among the lines drawn. */
    FileTransferWidget* entryOf(const QString& path) const;
    /** Plays the voice note at path as a click on its Listen does. */
    void listen(const QString& path);
    /** The transcript has laid its lines out. */
    void settle();
    /** A file entry of Amina's, or ours, in the log, updated to status. */
    void updateFile(int index, ToxFile::FileStatus status);

    const QString home;
    QuietMessages messages;
    std::unique_ptr<Settings> settings;
    Style style;
    std::unique_ptr<SmileyPack> smileys;
    std::unique_ptr<DocumentCache> documents;
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    ToxCorePtr core;
    DroppedAudio audio;
    QTemporaryDir files;
    ToxPk amina;
    FriendList friends;
    GroupList groups;

    std::unique_ptr<SessionChatLog> log;
    std::unique_ptr<QWidget> window;
    ChatWidget* view = nullptr;
    QHash<int, QString> paths;
    QHash<int, ToxFile> tox;
};

void TestPlayNext::initTestCase()
{
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/')) || !files.isValid()) {
        QSKIP("The settings would not stay in the test's home");
    }
    if (!AirVoiceEncoder::canEncode() || !AirVoiceDecoder::canDecode() || !AirVideoFrame::canRead()) {
        QSKIP("This build's FFmpeg writes or reads no voice note, or reads no video");
    }
    Q_INIT_RESOURCE(translations);
    settings.reset(new Settings(messages));
    settings->setUseEmoticons(false);
    smileys.reset(new SmileyPack(*settings));
    std::ignore = smileys->getEmoticons();
    documents.reset(new DocumentCache(*smileys, *settings));
    core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core to take the files of");
    }
    uint8_t bytes[ToxPk::size];
    std::fill(std::begin(bytes), std::end(bytes), uint8_t{0x21});
    amina = ToxPk(bytes);
    friends.addFriend(1, amina, *settings)->setName(QStringLiteral("Amina"));
    AirCirclePlayer::PlayedMarks marks;
    marks.played = [](const QByteArray& id) { return playedIds().contains(id); };
    marks.mark = [](const QByteArray& id) { playedIds().insert(id); };
    AirCirclePlayer::instance().setPlayedMarks(marks);
    // The autoplay of circles as the test says: neither less motion nor less power.
    AirCirclePlayer::instance().setSystemAsks([] { return AirCirclePlayer::SystemAsks(); });
}

void TestPlayNext::cleanupTestCase()
{
    AirCirclePlayer::instance().stopAll();
    AirCirclePlayer::instance().setPlayedMarks(AirCirclePlayer::PlayedMarks());
    AirCirclePlayer::instance().setSystemAsks(nullptr);
    core.reset();
    documents.reset();
    smileys.reset();
    settings.reset();
}

void TestPlayNext::init()
{
    playedIds().clear();
    paths.clear();
    tox.clear();
    AirVoicePlayer::instance().setAudio(&audio);
    AirCirclePlayer::instance().setAudio(&audio);
    AirVoicePlayer::instance().setSpeed(Air::PlaybackSpeed::normal);
}

void TestPlayNext::cleanup()
{
    AirVoicePlayer::instance().stop();
    AirCirclePlayer::instance().stopAll();
    AirVoicePlayer::instance().setAudio(nullptr);
    AirCirclePlayer::instance().setAudio(nullptr);
    view = nullptr;
    window.reset();
    log.reset();
}

void TestPlayNext::open(const QVector<Entry>& entries, int height)
{
    constexpr double pi = 3.14159265358979323846;
    std::vector<int16_t> tone(static_cast<size_t>(48 * noteMs));
    for (size_t index = 0; index < tone.size(); ++index) {
        const double phase = 2.0 * pi * 440.0 * static_cast<double>(index) / 48000.0;
        tone[index] = static_cast<int16_t>(6000.0 * std::sin(phase));
    }
    log.reset(new SessionChatLog(*core, friends, groups));
    uint32_t fileNumber = 1;
    for (int index = 0; index < entries.size(); ++index) {
        const Entry& entry = entries[index];
        const QDateTime at = timeOf(index);
        if (entry.what == Entry::What::Text) {
            Message message;
            message.isAction = false;
            message.content = QStringLiteral("Words of entry %1.").arg(index);
            message.timestamp = at;
            log->onMessageReceived(amina, message);
            continue;
        }
        QString name;
        QString path;
        QByteArray id;
        if (entry.what == Entry::What::Circle) {
            name = QStringLiteral("circle_0000a%1b0.mp4").arg(index, 2, 10, QLatin1Char('0'));
            path = files.filePath(name);
            letGoOf(path);
            QFile::remove(path);
            QVERIFY(QFile::copy(fixture, path));
            QVERIFY(QFile::setPermissions(path, QFile::ReadOwner | QFile::WriteOwner));
            id = Air::VideoMessage::writeTag(fixtureMs, Air::VideoMessage::sidePx,
                                             QByteArray(Air::VideoMessage::randomBytes,
                                                        static_cast<char>(0x30 + index)));
        } else {
            name = entry.what == Entry::What::Voice
                       ? QStringLiteral("voice_0a1b2c%1.file.m4a").arg(index, 2, 10, QLatin1Char('0'))
                       : QStringLiteral("Lecture %1.m4a").arg(index);
            path = files.filePath(name);
            // A test before wrote one of that name: the encoder writes no file over another.
            letGoOf(path);
            QFile::remove(path);
            QVERIFY(AirVoiceEncoder::encode(tone, 48000, path));
        }
        ToxFile file(fileNumber++, 0, name, path, static_cast<uint64_t>(QFileInfo(path).size()),
                     entry.ours ? ToxFile::SENDING : ToxFile::RECEIVING);
        file.friendId = 1;
        file.resumeFileId = id.isEmpty() ? QByteArray(32, static_cast<char>(0x50 + index)) : id;
        file.status = ToxFile::INITIALIZING;
        const ToxPk sender = entry.ours ? core->getSelfPublicKey() : amina;
        log->onFileUpdated(sender, file);
        if (entry.status != ToxFile::INITIALIZING) {
            file.status = entry.status;
            log->onFileUpdated(sender, file);
        }
        paths.insert(index, path);
        tox.insert(index, file);
    }
    window.reset(new QWidget());
    window->resize(560, height);
    view = new ChatWidget(*log, *core, *documents, *smileys, *settings, style, messages,
                          window.get(), ChatWidget::Kind::Person);
    view->resize(560, height);
    window->show();
    QVERIFY(QTest::qWaitForWindowExposed(window.get()));
    window->activateWindow();
    QVERIFY(QTest::qWaitForWindowActive(window.get()));
    settle();
}

void TestPlayNext::updateFile(int index, ToxFile::FileStatus status)
{
    ToxFile file = tox.value(index);
    file.status = status;
    tox.insert(index, file);
    log->onFileUpdated(file.direction == ToxFile::SENDING ? core->getSelfPublicKey() : amina, file);
}

void TestPlayNext::settle()
{
    QElapsedTimer waited;
    waited.start();
    QRectF lastScene;
    int lastValue = -1;
    int steadyFor = 0;
    while (steadyFor < 3 && waited.elapsed() < 10000) {
        QTest::qWait(50);
        const QRectF scene = view->sceneRect();
        const int value = view->verticalScrollBar()->value();
        steadyFor = scene == lastScene && value == lastValue ? steadyFor + 1 : 0;
        lastScene = scene;
        lastValue = value;
    }
    QVERIFY2(steadyFor >= 3, "The transcript kept laying its lines out");
}

FileTransferWidget* TestPlayNext::entryOf(const QString& path) const
{
    for (const ChatLine::Ptr& line : view->spokenLines()) {
        FileTransferWidget* const card = line ? cardOf(*line) : nullptr;
        if (card && card->file().filePath == path) {
            return card;
        }
    }
    return nullptr;
}

void TestPlayNext::listen(const QString& path)
{
    AirVoicePlayer::instance().toggle(path);
    QVERIFY(AirVoicePlayer::instance().isPlaying(path));
}

/**
 * Two voice notes, a circle and a voice note, theirs and ours, with words between: the first heard to
 * its end starts the next, which starts the circle with sound and grown, whose end takes its dot and
 * starts the last note at the voice notes' speed; after the last nothing plays. A screen reader is
 * told of each one that starts by itself, not of the first, nor of the end.
 */
void TestPlayNext::theNextVoiceNoteThenACircleThenAVoiceNoteStartByThemselves()
{
    using What = Entry::What;
    open({{What::Voice, false}, {What::Text}, {What::Voice, true}, {What::Circle, false},
          {What::Voice, false}, {What::Text}});
    const QString first = pathOf(0);
    const QString second = pathOf(2);
    const QString circle = pathOf(3);
    const QString last = pathOf(4);
    AirVoicePlayer& voices = AirVoicePlayer::instance();
    AirCirclePlayer& circles = AirCirclePlayer::instance();
    voices.setSpeed(150);
    listen(first);
    // The first, started by the person, says nothing new.
    QCOMPARE(saidBy(*view), QString());
    QTRY_VERIFY_WITH_TIMEOUT(voices.isPlaying(second), noteEndsMs);
    QVERIFY(!voices.isPlaying(first));
    QCOMPARE(voices.speed(), 150);
    QCOMPARE(saidBy(*view), QStringLiteral("Next voice message"));
    // The person changes the speed on the way: it holds for the ones after.
    voices.setSpeed(200);
    QTRY_COMPARE_WITH_TIMEOUT(circles.mode(circle), AirCirclePlayer::Mode::Sound, noteEndsMs);
    QVERIFY(!voices.isPlaying(second));
    QCOMPARE(saidBy(*view), QStringLiteral("Next video message"));
    FileTransferWidget* const circleEntry = entryOf(circle);
    QVERIFY(circleEntry && circleEntry->circleTile());
    QVERIFY(circleEntry->circleTile()->showsUnreadDot());
    QTRY_COMPARE_WITH_TIMEOUT(circleEntry->circleTile()->side(), Air::VideoMessage::grownSide, 2000);
    QTRY_VERIFY_WITH_TIMEOUT(voices.isPlaying(last), static_cast<int>(fixtureMs) + 2000);
    // Back at rest, or at its muted autoplay again.
    QVERIFY(circles.mode(circle) != AirCirclePlayer::Mode::Sound);
    QVERIFY(!circleEntry->circleTile()->showsUnreadDot());
    QCOMPARE(voices.speed(), 200);
    QCOMPARE(saidBy(*view), QStringLiteral("Next voice message"));
    // The last: nothing more plays, and nothing more is said.
    QTRY_VERIFY_WITH_TIMEOUT(!voices.isPlaying(last), noteEndsMs);
    QTest::qWait(600);
    for (int index = 0; index < 6; ++index) {
        QVERIFY(!voices.isPlaying(pathOf(index)));
        // The muted autoplay may come back to the circle (VIDEO-MESSAGES.md section 5).
        QVERIFY(circles.mode(pathOf(index)) != AirCirclePlayer::Mode::Sound);
    }
}

/** The chain goes down the log only, and an audio file between is passed over, never played. */
void TestPlayNext::aNoteAboveIsNeverPlayedAndAnAudioFileIsPassedOver()
{
    using What = Entry::What;
    open({{What::Voice}, {What::Voice}, {What::Audio}, {What::Voice}});
    AirVoicePlayer& voices = AirVoicePlayer::instance();
    listen(pathOf(1));
    QTRY_VERIFY_WITH_TIMEOUT(voices.isPlaying(pathOf(3)), 2 * noteEndsMs);
    QVERIFY(!voices.isPlaying(pathOf(2)));
    QTRY_VERIFY_WITH_TIMEOUT(!voices.isPlaying(pathOf(3)), noteEndsMs);
    QTest::qWait(600);
    QVERIFY(!voices.isPlaying(pathOf(0)));
    QVERIFY(!voices.isPlaying(pathOf(2)));
    // An audio file heard to its end starts nothing either.
    listen(pathOf(2));
    QTRY_VERIFY_WITH_TIMEOUT(!voices.isPlaying(pathOf(2)), noteEndsMs);
    QTest::qWait(600);
    QVERIFY(!voices.isPlaying(pathOf(3)));
}

/** A pause ends the chain; Listen again goes on from there, and its end starts the next. */
void TestPlayNext::aPauseEndsTheChain()
{
    using What = Entry::What;
    open({{What::Voice}, {What::Voice}});
    AirVoicePlayer& voices = AirVoicePlayer::instance();
    listen(pathOf(0));
    QTest::qWait(300);
    voices.toggle(pathOf(0));
    QVERIFY(!voices.isPlaying(pathOf(0)));
    QTest::qWait(noteEndsMs);
    QVERIFY(!voices.isPlaying(pathOf(1)));
    voices.toggle(pathOf(0));
    QTRY_VERIFY_WITH_TIMEOUT(voices.isPlaying(pathOf(1)), noteEndsMs);
}

/**
 * A seek by hand that leaves less than 400 ms: the end is the hand's, nothing follows; one that
 * leaves more is the file's own end.
 */
void TestPlayNext::aSeekByHandToTheEndEndsTheChain()
{
    using What = Entry::What;
    open({{What::Voice}, {What::Voice}});
    AirVoicePlayer& voices = AirVoicePlayer::instance();
    listen(pathOf(0));
    QTRY_VERIFY_WITH_TIMEOUT(voices.lengthMs(pathOf(0)) > 0, 2000);
    const double length = static_cast<double>(voices.lengthMs(pathOf(0)));
    voices.seek(pathOf(0), (length - 200.0) / length);
    QTRY_VERIFY_WITH_TIMEOUT(!voices.isPlaying(pathOf(0)), noteEndsMs);
    QTest::qWait(600);
    QVERIFY(!voices.isPlaying(pathOf(1)));

    // Paused by a seek on the knob of a note that does not play, as AirVoiceNote places it.
    voices.place(pathOf(0), qRound64(length) - 150);
    voices.toggle(pathOf(0));
    QTRY_VERIFY_WITH_TIMEOUT(!voices.isPlaying(pathOf(0)), noteEndsMs);
    QTest::qWait(600);
    QVERIFY(!voices.isPlaying(pathOf(1)));

    // A seek that leaves 600 ms, then heard to the end: its own end.
    listen(pathOf(0));
    voices.seek(pathOf(0), (length - 600.0) / length);
    QTRY_VERIFY_WITH_TIMEOUT(voices.isPlaying(pathOf(1)), noteEndsMs);
}

/**
 * The chat left while a note plays: it plays on behind, as before, and its end starts nothing; back
 * in the chat, the next start is a chain again.
 */
void TestPlayNext::leavingTheChatEndsTheChainAndTheNotePlaysOn()
{
    using What = Entry::What;
    open({{What::Voice}, {What::Voice}});
    AirVoicePlayer& voices = AirVoicePlayer::instance();
    listen(pathOf(0));
    QTest::qWait(200);
    view->hide();
    QTest::qWait(100);
    view->show();
    QVERIFY(voices.isPlaying(pathOf(0)));
    QTRY_VERIFY_WITH_TIMEOUT(!voices.isPlaying(pathOf(0)), noteEndsMs);
    QTest::qWait(600);
    QVERIFY(!voices.isPlaying(pathOf(1)));
    listen(pathOf(0));
    QTRY_VERIFY_WITH_TIMEOUT(voices.isPlaying(pathOf(1)), noteEndsMs);
}

/**
 * The window minimised while a circle plays with sound: it plays on (only a conversation left stops
 * it), and its end starts nothing, the conversation not open all the while.
 */
void TestPlayNext::minimisingLeavesACircleWithSoundPlayingAndEndsTheChain()
{
    using What = Entry::What;
    open({{What::Circle}, {What::Voice}});
    AirCirclePlayer& circles = AirCirclePlayer::instance();
    AirVoicePlayer& voices = AirVoicePlayer::instance();
    FileTransferWidget* const entry = entryOf(pathOf(0));
    QVERIFY(entry && entry->circleTile());
    QTRY_VERIFY_WITH_TIMEOUT(!entry->circlePath().isEmpty(), 3000);
    entry->circleTile()->tap();
    QCOMPARE(circles.mode(pathOf(0)), AirCirclePlayer::Mode::Sound);
    QTest::qWait(300);
    window->showMinimized();
    QTRY_VERIFY_WITH_TIMEOUT(window->isMinimized(), 2000);
    QTest::qWait(200);
    QCOMPARE(circles.mode(pathOf(0)), AirCirclePlayer::Mode::Sound);
    window->showNormal();
    // Heard to its end: back at rest, or straight back to its muted autoplay (VIDEO-MESSAGES.md §5).
    QTRY_VERIFY_WITH_TIMEOUT(circles.mode(pathOf(0)) != AirCirclePlayer::Mode::Sound,
                             static_cast<int>(fixtureMs) + 2000);
    QTest::qWait(600);
    QVERIFY(!voices.isPlaying(pathOf(1)));
}

/**
 * A call or a recording stops a voice note (AirVoicePlayer::stop): a circle with sound plays on but
 * its end starts nothing, and a chain that waits for its next one ends.
 */
void TestPlayNext::aCallOrARecordingEndsTheChain()
{
    using What = Entry::What;
    open({{What::Circle}, {What::Voice}, {What::Voice}, {What::Voice, false, ToxFile::TRANSMITTING}});
    AirCirclePlayer& circles = AirCirclePlayer::instance();
    AirVoicePlayer& voices = AirVoicePlayer::instance();
    FileTransferWidget* const entry = entryOf(pathOf(0));
    QVERIFY(entry && entry->circleTile());
    QTRY_VERIFY_WITH_TIMEOUT(!entry->circlePath().isEmpty(), 3000);
    entry->circleTile()->tap();
    QTest::qWait(300);
    // A call rings (ChatForm::onAvInvite), or a recording starts (GenericChatForm).
    voices.stop();
    QCOMPARE(circles.mode(pathOf(0)), AirCirclePlayer::Mode::Sound);
    // Heard to its end: back at rest, or straight back to its muted autoplay (VIDEO-MESSAGES.md §5).
    QTRY_VERIFY_WITH_TIMEOUT(circles.mode(pathOf(0)) != AirCirclePlayer::Mode::Sound,
                             static_cast<int>(fixtureMs) + 2000);
    QTest::qWait(600);
    QVERIFY(!voices.isPlaying(pathOf(1)));

    // A chain that waits for a note that comes: a call ends it, and the note plays not when here.
    listen(pathOf(2));
    QTRY_VERIFY_WITH_TIMEOUT(!voices.isPlaying(pathOf(2)), noteEndsMs);
    QTest::qWait(300);
    voices.stop();
    updateFile(3, ToxFile::FINISHED);
    QTest::qWait(600);
    QVERIFY(!voices.isPlaying(pathOf(3)));
}

/**
 * A next one whose bytes come by themselves is waited for and plays once whole; one that waits for a
 * tap ends the chain at it, fetching nothing, and so does one whose download stopped.
 */
void TestPlayNext::aNextOneThatComesIsWaitedForAndOneThatWaitsForATapEndsIt()
{
    using What = Entry::What;
    open({{What::Voice}, {What::Voice, false, ToxFile::TRANSMITTING},
          {What::Voice, false, ToxFile::INITIALIZING}, {What::Voice},
          {What::Voice, false, ToxFile::CANCELED}, {What::Voice}});
    AirVoicePlayer& voices = AirVoicePlayer::instance();
    listen(pathOf(0));
    QTRY_VERIFY_WITH_TIMEOUT(!voices.isPlaying(pathOf(0)), noteEndsMs);
    QTest::qWait(1500);
    QVERIFY(!voices.isPlaying(pathOf(1)));
    updateFile(1, ToxFile::FINISHED);
    QTRY_VERIFY_WITH_TIMEOUT(voices.isPlaying(pathOf(1)), 2000);
    // Its end meets one that waits for Accept: nothing plays, nothing is fetched.
    QTRY_VERIFY_WITH_TIMEOUT(!voices.isPlaying(pathOf(1)), noteEndsMs);
    QTest::qWait(800);
    for (int index = 2; index < 6; ++index) {
        QVERIFY(!voices.isPlaying(pathOf(index)));
    }
    QCOMPARE(log->at(ChatLogIdx(2)).getContentAsFile().file.status, ToxFile::INITIALIZING);
    // One whose download stopped ends it too.
    listen(pathOf(3));
    QTRY_VERIFY_WITH_TIMEOUT(!voices.isPlaying(pathOf(3)), noteEndsMs);
    QTest::qWait(800);
    QVERIFY(!voices.isPlaying(pathOf(4)));
    QVERIFY(!voices.isPlaying(pathOf(5)));
}

/**
 * The one that ended seen: the log moves the least that shows the next one whole. Not seen (the
 * person reads elsewhere): the log stays and a voice note plays where it stands.
 */
void TestPlayNext::theLogFollowsOnlyWhenTheOneThatEndedWasSeen()
{
    using What = Entry::What;
    QVector<Entry> entries{{What::Voice}};
    for (int index = 0; index < 30; ++index) {
        entries.append(Entry(What::Text));
    }
    entries.append(Entry(What::Voice));
    entries.append(Entry(What::Voice));
    open(entries, 600);
    AirVoicePlayer& voices = AirVoicePlayer::instance();
    QScrollBar* const bar = view->verticalScrollBar();
    bar->setValue(bar->minimum());
    settle();
    FileTransferWidget* const next = entryOf(pathOf(31));
    QVERIFY(next && next->graphicsProxyWidget());
    const auto inView = [this](FileTransferWidget* entry) {
        const QRectF box = entry->graphicsProxyWidget()->sceneBoundingRect();
        const QRectF shown = view->mapToScene(view->viewport()->rect()).boundingRect();
        return shown.contains(box);
    };
    QVERIFY(!inView(next));
    listen(pathOf(0));
    QTRY_VERIFY_WITH_TIMEOUT(voices.isPlaying(pathOf(31)), noteEndsMs);
    QTRY_VERIFY_WITH_TIMEOUT(inView(next), 2000);

    // Read elsewhere: the top again, and the end of the note at the foot heard off the screen.
    bar->setValue(bar->minimum());
    settle();
    const int stays = bar->value();
    QTRY_VERIFY_WITH_TIMEOUT(voices.isPlaying(pathOf(32)), 2 * noteEndsMs);
    // KHANDAQ (13.12.2026): the log does not follow: the next note stays off the screen and the log
    // where it was read. A line laid out again as the notes change may move it a pixel (593 for 592
    // in the Linux image under load); following would take it hundreds down, to the foot.
    FileTransferWidget* const after = entryOf(pathOf(32));
    QVERIFY(after && after->graphicsProxyWidget());
    QVERIFY(!inView(after));
    QVERIFY2(qAbs(bar->value() - stays) <= 2,
             qPrintable(QStringLiteral("%1 for %2").arg(bar->value()).arg(stays)));
}

/** A circle below while the person reads elsewhere: the log stays and the chain ends at the circle. */
void TestPlayNext::aCircleOffTheScreenEndsTheChain()
{
    using What = Entry::What;
    QVector<Entry> entries{{What::Voice}};
    for (int index = 0; index < 30; ++index) {
        entries.append(Entry(What::Text));
    }
    entries.append(Entry(What::Voice));
    for (int index = 0; index < 30; ++index) {
        entries.append(Entry(What::Text));
    }
    entries.append(Entry(What::Circle));
    entries.append(Entry(What::Text));
    open(entries, 600);
    AirVoicePlayer& voices = AirVoicePlayer::instance();
    QScrollBar* const bar = view->verticalScrollBar();
    bar->setValue(bar->minimum());
    settle();
    const QString circle = pathOf(62);
    listen(pathOf(31));
    QTRY_VERIFY_WITH_TIMEOUT(!voices.isPlaying(pathOf(31)), noteEndsMs);
    QTest::qWait(800);
    QVERIFY(AirCirclePlayer::instance().mode(circle) != AirCirclePlayer::Mode::Sound);
    QCOMPARE(bar->value(), bar->minimum());
}

/** The keyboard focus on the one that ended goes to the next one's Listen; elsewhere it stays. */
void TestPlayNext::theKeyboardFocusMovesWithIt()
{
    using What = Entry::What;
    open({{What::Voice}, {What::Voice}, {What::Circle}});
    AirVoicePlayer& voices = AirVoicePlayer::instance();
    FileTransferWidget* const first = entryOf(pathOf(0));
    FileTransferWidget* const second = entryOf(pathOf(1));
    FileTransferWidget* const circle = entryOf(pathOf(2));
    QVERIFY(first && second && circle);
    view->setFocus();
    first->focusPlayer();
    QTRY_VERIFY_WITH_TIMEOUT(first->playerHasFocus(), 2000);
    listen(pathOf(0));
    QTRY_VERIFY_WITH_TIMEOUT(voices.isPlaying(pathOf(1)), noteEndsMs);
    QTRY_VERIFY_WITH_TIMEOUT(second->playerHasFocus(), 1000);
    QVERIFY(!first->playerHasFocus());
    QTRY_COMPARE_WITH_TIMEOUT(AirCirclePlayer::instance().mode(pathOf(2)),
                              AirCirclePlayer::Mode::Sound, noteEndsMs);
    QTRY_VERIFY_WITH_TIMEOUT(circle->playerHasFocus(), 1000);
}

/** The output gone (another device chosen) pauses the note where it is; nothing follows. */
void TestPlayNext::theOutputGonePausesAndEndsTheChain()
{
    using What = Entry::What;
    open({{What::Voice}, {What::Voice}});
    AirVoicePlayer& voices = AirVoicePlayer::instance();
    listen(pathOf(0));
    QTRY_VERIFY_WITH_TIMEOUT(!DroppedSink::made.isEmpty(), 2000);
    QTest::qWait(200);
    for (DroppedSink* const sink : DroppedSink::made) {
        sink->kill();
    }
    QTRY_VERIFY_WITH_TIMEOUT(!voices.isPlaying(pathOf(0)), 500);
    QVERIFY(voices.positionMs(pathOf(0)) > 0);
    QTest::qWait(noteEndsMs);
    QVERIFY(!voices.isPlaying(pathOf(1)));
}

/**
 * A file that cannot be read part way (an audio file read a piece at a time, its later sound made
 * garbage): what was read plays, then it stands where it stopped. No end of the file is told, so no
 * chain could go on from it, and Listen reads that piece again.
 */
void TestPlayNext::aPieceThatCannotBeReadIsNoEnd()
{
    constexpr double pi = 3.14159265358979323846;
    std::vector<int16_t> tone(static_cast<size_t>(48000 * 40));
    for (size_t index = 0; index < tone.size(); ++index) {
        const double phase = 2.0 * pi * 330.0 * static_cast<double>(index) / 48000.0;
        tone[index] = static_cast<int16_t>(6000.0 * std::sin(phase));
    }
    const QString path = files.filePath(QStringLiteral("Talk.m4a"));
    QFile::remove(path);
    QVERIFY(AirVoiceEncoder::encode(tone, 48000, path));
    // The sound of the file's last 45 %, inside its box of media only, made garbage.
    QFile file(path);
    QVERIFY(file.open(QIODevice::ReadWrite));
    QByteArray bytes = file.readAll();
    qint64 mdat = -1;
    qint64 mdatSize = 0;
    for (qint64 at = 0; at + 8 <= bytes.size();) {
        const auto byte = [&bytes](qint64 i) { return static_cast<quint32>(static_cast<uchar>(bytes[static_cast<int>(i)])); };
        const qint64 size = (byte(at) << 24) | (byte(at + 1) << 16) | (byte(at + 2) << 8) | byte(at + 3);
        if (bytes.mid(static_cast<int>(at + 4), 4) == "mdat") {
            mdat = at + 8;
            mdatSize = size - 8;
            break;
        }
        if (size < 8) {
            break;
        }
        at += size;
    }
    QVERIFY2(mdat > 0 && mdatSize > 1000, "no box of media in the file");
    quint32 noise = 0x2545F491u;
    for (qint64 at = mdat + mdatSize * 55 / 100; at < mdat + mdatSize; ++at) {
        noise ^= noise << 13;
        noise ^= noise >> 17;
        noise ^= noise << 5;
        bytes[static_cast<int>(at)] = static_cast<char>(noise & 0xFFu);
    }
    QVERIFY(file.seek(0));
    QCOMPARE(file.write(bytes), static_cast<qint64>(bytes.size()));
    file.close();

    AirVoicePlayer& player = AirVoicePlayer::instance();
    QSignalSpy ends(&player, &AirVoicePlayer::playedToEnd);
    QSignalSpy failures(&player, &AirVoicePlayer::failed);
    player.setSpeed(200);
    // From a little before the end of the first piece read (20 s), at 2x.
    player.seek(path, 0.3);
    QVERIFY(player.isPlaying(path));
    QTRY_VERIFY_WITH_TIMEOUT(!player.isPlaying(path), 15000);
    QVERIFY(failures.isEmpty());
    QVERIFY(ends.isEmpty());
    const qint64 stood = player.positionMs(path);
    QVERIFY2(stood > 15000 && stood < 30000, qPrintable(QString::number(stood)));
    player.setSpeed(Air::PlaybackSpeed::normal);
}

/**
 * A note of ours is here while its file is on this computer (docs/PLAY-NEXT.md section 1): one that
 * still goes, or waits to go, plays in the chain and shows that it plays, its Listen a Pause a tap
 * takes.
 */
void TestPlayNext::aNoteOfOursPlaysWhileItGoes()
{
    using What = Entry::What;
    open({{What::Voice}, {What::Voice, true, ToxFile::TRANSMITTING}});
    AirVoicePlayer& voices = AirVoicePlayer::instance();
    FileTransferWidget* const ours = entryOf(pathOf(1));
    QVERIFY(ours);
    QAbstractButton* const button = ours->findChild<QAbstractButton*>(QStringLiteral("voiceListen"));
    QVERIFY(button);
    QTRY_VERIFY_WITH_TIMEOUT(button->isEnabled(), 2000);
    // Its length, read from its file as it shows, not its size.
    const AirVoiceWave* const wave = ours->findChild<AirVoiceWave*>();
    QVERIFY(wave);
    QTRY_VERIFY_WITH_TIMEOUT(wave->length() > noteMs / 2, 2000);
    listen(pathOf(0));
    QTRY_VERIFY_WITH_TIMEOUT(voices.isPlaying(pathOf(1)), noteEndsMs);
    QTRY_COMPARE_WITH_TIMEOUT(button->text(), QStringLiteral("Pause"), 1000);
    button->click();
    QVERIFY(!voices.isPlaying(pathOf(1)));
}

int main(int argc, char* argv[])
{
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    AirStyle::installFonts();
    TestPlayNext test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "playnext_test.moc"
