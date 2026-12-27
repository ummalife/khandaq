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

// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 9): video messages, the circles, on the desktop's
// own path. The desktop plays circles and records none (section 7). The circles here are made by
// the tests: the fixture of two seconds of generated colours and a tone (test/model/fixtures), and
// ids written by Air::VideoMessage::writeTag. Nothing touches a camera, a microphone or the sound of
// the computer: the sound goes to an output that keeps what it is handed.

#include "audio/iaudiocontrol.h"
#include "audio/iaudiosink.h"
#include "audio/iaudiosource.h"
#include "src/chatlog/airbubbleitem.h"
#include "src/chatlog/chatlinecontentproxy.h"
#include "src/chatlog/chatmessage.h"
#include "src/chatlog/chatwidget.h"
#include "src/chatlog/content/aircircletile.h"
#include "src/chatlog/content/airlabel.h"
#include "src/chatlog/content/filetransferwidget.h"
#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/core/corefile.h"
#include "src/core/toxfile.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/aircircleencoder.h"
#include "src/model/air/airmodel.h"
#include "src/model/air/airvideoframe.h"
#include "src/model/air/airvideomessage.h"
#include "src/model/air/airvoicedecoder.h"
#include "src/model/friend.h"
#include "src/model/names/namerules.h"
#include "src/model/sessionchatlog.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/widget/air/aircircleplayer.h"
#include "src/widget/air/airlistview.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"
#include "src/widget/translator.h"

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoresettings.h"
#include "test/widget/openfiles.h"

#include <QApplication>
#include <QColor>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QFileInfo>
#include <QImage>
#include <QPainter>
#include <QScrollBar>
#include <QSet>
#include <QSignalSpy>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <cmath>
#include <memory>
#include <vector>

/** An output that plays nothing and keeps the sound handed to it, one channel. */
class KeptSink : public QObject, public IAudioSink
{
    Q_OBJECT
public:
    void playAudioBuffer(const int16_t* data, int samples, unsigned channels, int rate) const override
    {
        if (data && samples > 0 && channels == 1) {
            if (likeOpenAL && !queueLikeOpenAL(samples, rate)) {
                droppedSamples += samples;
                return;
            }
            heard.insert(heard.end(), data, data + samples);
            heardRate = rate;
        }
    }

    /**
     * KHANDAQ (task 26, 08.12.2026): an output that queues as OpenAL's backend does
     * (OpenAL::queueBuffer): a buffer plays at its rate after the one before it, from the first;
     * while 16 are queued and none has ended, a buffer that comes is dropped. Whether it was queued.
     */
    static bool queueLikeOpenAL(int samples, int rate)
    {
        if (!playing.isValid()) {
            playing.start();
            playedToUs = 0;
            queuedEndsUs.clear();
        }
        const qint64 now = playing.nsecsElapsed() / 1000;
        int ended = 0;
        for (const qint64 end : queuedEndsUs) {
            ended += end <= now ? 1 : 0;
        }
        if (ended == 0 && queuedEndsUs.size() >= 16) {
            return false;
        }
        queuedEndsUs.erase(queuedEndsUs.begin(), queuedEndsUs.begin() + ended);
        playedToUs = qMax(playedToUs, now) + qint64{samples} * 1000000 / rate;
        queuedEndsUs.push_back(playedToUs);
        return true;
    }

    static void resetOpenAL(bool on)
    {
        likeOpenAL = on;
        droppedSamples = 0;
        playing.invalidate();
        queuedEndsUs.clear();
        playedToUs = 0;
    }
    void playMono16Sound(const IAudioSink::Sound&, const QString&) override {}
    void startLoop() override {}
    void stopLoop() override {}
    operator bool() const override
    {
        return true;
    }

    SIGNAL_IMPL(KeptSink, finishedPlaying, void)
    SIGNAL_IMPL(KeptSink, invalidated, void)

    static std::vector<int16_t> heard;
    static int heardRate;
    static bool likeOpenAL;
    static qint64 droppedSamples;
    /** Since the first buffer; when the last one queued ends being played, in microseconds. */
    static QElapsedTimer playing;
    static qint64 playedToUs;
    static std::vector<qint64> queuedEndsUs;
};

std::vector<int16_t> KeptSink::heard;
int KeptSink::heardRate = 0;
bool KeptSink::likeOpenAL = false;
qint64 KeptSink::droppedSamples = 0;
QElapsedTimer KeptSink::playing;
qint64 KeptSink::playedToUs = 0;
std::vector<qint64> KeptSink::queuedEndsUs;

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

class KeptAudio : public IAudioControl
{
public:
    ~KeptAudio() override;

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
        return std::unique_ptr<IAudioSink>(new KeptSink);
    }
    std::unique_ptr<IAudioSink> makeCallSink() override
    {
        return std::unique_ptr<IAudioSink>(new KeptSink);
    }
    std::unique_ptr<IAudioSource> makeSource() override
    {
        return std::unique_ptr<IAudioSource>();
    }
};

KeptAudio::~KeptAudio() = default;

const QDateTime fiveOClock(QDate(2026, 11, 29), QTime(17, 5));
/** The fixture: 480 square, 30 a second, a second of blue, then a second of sand, a 440 Hz tone. */
const QString fixture = QStringLiteral(":/videos/circle-two-seconds.mp4");
constexpr qint64 fixtureMs = 2000;

ChatMessage::AirLook amina()
{
    ChatMessage::AirLook look;
    look.who = QStringLiteral("Amina");
    look.tone = 2;
    look.spokenWho = look.who;
    return look;
}

ChatMessage::AirLook ours()
{
    ChatMessage::AirLook look;
    look.who = QStringLiteral("You");
    look.own = true;
    look.hasMark = true;
    look.status = Air::EntryStatus::Delivered;
    return look;
}

/** The id of a circle of ms, made anew by seed. */
QByteArray circleId(qint64 ms, char seed)
{
    return Air::VideoMessage::writeTag(ms, Air::VideoMessage::sidePx,
                                       QByteArray(Air::VideoMessage::randomBytes, seed));
}

/** A circle as a file: its name, its size and its id; at path once here. */
ToxFile circleFile(uint32_t number, const QString& path, qint64 size, qint64 ms,
                   ToxFile::FileDirection direction, ToxFile::FileStatus status)
{
    ToxFile file(number, 0, QStringLiteral("circle_1a2b3c4%1.mp4").arg(number % 10), path,
                 static_cast<uint64_t>(size), direction);
    file.resumeFileId = circleId(ms, static_cast<char>(0x40 + number));
    file.status = status;
    return file;
}

FileTransferWidget* cardOf(const ChatLine& line)
{
    const auto* const proxy = qobject_cast<ChatLineContentProxy*>(line.getContent(1));
    return proxy ? qobject_cast<FileTransferWidget*>(proxy->getWidget()) : nullptr;
}

bool blue(const QImage& image)
{
    const QColor colour = image.pixelColor(image.width() / 2, image.height() / 2);
    return colour.blue() > colour.red() + 60;
}

/** Blue a quarter down the middle of a tile: clear of its play mark and its plates. */
bool blueOnTile(const QImage& image)
{
    const QColor colour = image.pixelColor(image.width() / 2, image.height() / 4);
    return colour.blue() > colour.red() + 60;
}

bool sand(const QImage& image)
{
    const QColor colour = image.pixelColor(image.width() / 2, image.height() / 2);
    return colour.red() > colour.blue() + 60;
}

/** The marks of circles played, as the local store keeps them, here in memory. */
QSet<QByteArray>& playedIds()
{
    static QSet<QByteArray> ids;
    return ids;
}

/** Puts the player back as the next test finds it: nothing plays, through no output. */
struct PlayerReset
{
    ~PlayerReset()
    {
        AirCirclePlayer::instance().stopAll();
        AirCirclePlayer::instance().setAudio(nullptr);
        AirCirclePlayer::instance().setSystemAsks(nullptr);
    }
};

/**
 * KHANDAQ (27.12.2026): while it lives every read of a sound waits microseconds after each packet
 * (AirVoiceDecoder::setPacketLingerForTest); none once it goes.
 */
struct PacketLinger
{
    explicit PacketLinger(int microseconds)
    {
        AirVoiceDecoder::setPacketLingerForTest(microseconds);
    }
    ~PacketLinger()
    {
        AirVoiceDecoder::setPacketLingerForTest(0);
    }
};

/** What the system asks, as a test gives it: neither less motion nor less power, at first. */
AirCirclePlayer::SystemAsks& asked()
{
    static AirCirclePlayer::SystemAsks now;
    return now;
}

/** The player reads what the test gives it, whatever this computer asks. */
void askAsTheTestSays()
{
    asked() = AirCirclePlayer::SystemAsks();
    AirCirclePlayer::instance().setSystemAsks([] { return asked(); });
}
} // namespace

class TestVideoMessage : public QObject
{
    Q_OBJECT
public:
    explicit TestVideoMessage(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void cleanupTestCase();
    void init();

    void aCircleOfTheirsBeforeItsBytesSaysItsLengthSizeAndDownload();
    void aTapOnACircleOfAGroupTakesItAndStopsIt();
    void aTapOnACircleOfOursThatGoesPlaysIt();
    void whatIsNotACircleByTheRulesStaysWhatItWas();
    void aCircleStandsRoundWithoutABubbleItsMetaOnAPlate();
    void aCircleThatIsHereShowsItsFirstPicture();
    void aMutedAutoplayLoopsAndNeverTakesTheDot();
    void aTapPlaysWithSoundGrowsRunsTheRingAndPauses();
    void itsSoundGoesWholeAndInStepWithThePictureThroughOpenALsQueue();
    void oneCircleAutoplaysAtATime();
    void aCircleScrolledAwayStops();
    void aCircleThatStopsLetsGoOfItsFile();
    void aCircleLetGoWhileItsLongSoundIsReadWaitsForNoneOfIt();
    void aFileThatDoesNotPlayIsNotAskedForAgain();
    void theTranscriptAutoplaysTheNearestToTheEndOnlyWhenItMay();
    void theChatListAndAReplySayVideoMessage();
    void aCircleOfOursThatWaitsHasTheClockOnThePlateOfItsTime();
    void aScreenReaderHearsOneElement();
    void circleShots();

private:
    /** A copy of the fixture under a circle's name in dir; empty when it cannot be written. */
    QString copyOfFixture(const QTemporaryDir& dir, const QString& name) const;
    ChatMessage::Ptr entryOf(const ChatMessage::AirLook& look, const ToxFile& file);

    const QString home;
    QuietMessages messages;
    std::unique_ptr<Settings> settings;
    Style style;
    std::unique_ptr<SmileyPack> smileys;
    std::unique_ptr<DocumentCache> documents;
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    ToxCorePtr core;
    KeptAudio audio;
};

void TestVideoMessage::initTestCase()
{
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        QSKIP("The settings would not stay in the test's home");
    }
    if (!AirVideoFrame::canRead()) {
        QSKIP("This build's FFmpeg reads no video: circles stay videos");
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
    AirCirclePlayer::PlayedMarks marks;
    marks.played = [](const QByteArray& id) { return playedIds().contains(id); };
    marks.mark = [](const QByteArray& id) { playedIds().insert(id); };
    AirCirclePlayer::instance().setPlayedMarks(marks);
}

void TestVideoMessage::cleanupTestCase()
{
    AirCirclePlayer::instance().stopAll();
    AirCirclePlayer::instance().setPlayedMarks(AirCirclePlayer::PlayedMarks());
    core.reset();
    documents.reset();
    smileys.reset();
    settings.reset();
}

void TestVideoMessage::init()
{
    playedIds().clear();
    KeptSink::heard.clear();
    KeptSink::resetOpenAL(false);
    QGuiApplication::setLayoutDirection(Qt::LeftToRight);
}

QString TestVideoMessage::copyOfFixture(const QTemporaryDir& dir, const QString& name) const
{
    const QString path = dir.filePath(name);
    QFile::remove(path);
    return QFile::copy(fixture, path) && QFile::setPermissions(path, QFile::ReadOwner | QFile::WriteOwner)
               ? path
               : QString();
}

ChatMessage::Ptr TestVideoMessage::entryOf(const ChatMessage::AirLook& look, const ToxFile& file)
{
    const ChatMessage::Ptr line = ChatMessage::createFileTransferMessage(
        look, *core->getCoreFile(), file, fiveOClock, Air::EntryMarks{}, *documents, *smileys,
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
 * Before it is here: round and sunken, its length from its tag in the middle, its size, Download
 * (the desktop's Accept) as what a tap does, and the unread dot; under way, the ring of its
 * transfer and Cancel.
 */
void TestVideoMessage::aCircleOfTheirsBeforeItsBytesSaysItsLengthSizeAndDownload()
{
    ToxFile file = circleFile(1, QString(), 1600000, 12500, ToxFile::RECEIVING, ToxFile::INITIALIZING);
    const ChatMessage::Ptr line = entryOf(amina(), file);
    FileTransferWidget* const card = cardOf(*line);
    QVERIFY(card);
    QVERIFY(card->isCircle());
    AirCircleTile* const tile = card->circleTile();
    QVERIFY(tile);
    QCOMPARE(tile->side(), Air::VideoMessage::tileSide);
    QCOMPARE(card->heightForWidth(560), Air::VideoMessage::tileSide);
    QVERIFY(tile->path().isEmpty());
    QVERIFY(tile->showsUnreadDot());
    QCOMPARE(tile->actionWords(), AirStrings::fileActionText(Air::FileAction::Accept));
    QVERIFY(tile->ringShare() < 0);
    // No line of a file, no buttons under it: the tile is all of it.
    QVERIFY(!card->findChild<QWidget*>(QStringLiteral("fileAction0")));
    // Sunken near its top edge, where nothing is written.
    const QImage drawn = tile->grab().toImage();
    QCOMPARE(drawn.pixelColor(drawn.width() / 2, 12).rgb(),
             AirStyle::instance().color(AirTokens::Color::Sunken).rgb());

    file.status = ToxFile::TRANSMITTING;
    file.progress.addSample(800000, QTime::currentTime());
    card->onFileTransferUpdate(file);
    QVERIFY(qAbs(tile->ringShare() - 0.5) < 0.01);
    QCOMPARE(tile->actionWords(), AirStrings::fileActionText(Air::FileAction::Cancel));
}

/** In a group a tap fetches a circle that waits for it, and stops one that comes. */
void TestVideoMessage::aTapOnACircleOfAGroupTakesItAndStopsIt()
{
    ToxFile file = circleFile(2, QString(), 1600000, 8000, ToxFile::RECEIVING, ToxFile::INITIALIZING);
    const ChatMessage::Ptr line = entryOf(amina(), file);
    FileTransferWidget* const card = cardOf(*line);
    QVERIFY(card && card->isCircle());
    card->setConversation(true, QStringLiteral("Family"), true);
    QSignalSpy wanted(card, &FileTransferWidget::groupFileWanted);
    card->circleTile()->tap();
    QCOMPARE(wanted.size(), 1);
    QCOMPARE(wanted.at(0).at(1).toBool(), true);
    file.status = ToxFile::TRANSMITTING;
    card->onFileTransferUpdate(file);
    card->circleTile()->tap();
    QCOMPARE(wanted.size(), 2);
    QCOMPARE(wanted.at(1).at(1).toBool(), false);
}

/**
 * KHANDAQ (MED-19, 12.12.2026, as on the phones): one of ours, here while it goes, plays on a tap
 * with the ring of its transfer under the play mark, and nothing stops its sending (the menu's
 * Delete does, MESSAGE-MENU.md 2.2); one that failed is sent again by a tap, as before.
 */
void TestVideoMessage::aTapOnACircleOfOursThatGoesPlaysIt()
{
    PlayerReset reset;
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = copyOfFixture(dir, QStringLiteral("circle_1a2b3c4e.mp4"));
    QVERIFY(!path.isEmpty());
    AirCirclePlayer& player = AirCirclePlayer::instance();
    player.setAudio(&audio);
    ToxFile file = circleFile(24, path, QFileInfo(path).size(), fixtureMs, ToxFile::SENDING,
                              ToxFile::INITIALIZING);
    const ChatMessage::Ptr line = entryOf(ours(), file);
    FileTransferWidget* const card = cardOf(*line);
    QVERIFY(card && card->isCircle());
    card->setConversation(true, QStringLiteral("Family"), true);
    QSignalSpy cancelled(card, &FileTransferWidget::groupFileSendCancelled);
    file.status = ToxFile::TRANSMITTING;
    file.progress.addSample(QFileInfo(path).size() / 2, QTime::currentTime());
    card->onFileTransferUpdate(file);
    AirCircleTile* const tile = card->circleTile();
    QCOMPARE(tile->path(), path);
    QCOMPARE(tile->actionWords(), AirStrings::text(AirStrings::Text::VideoMessagePlay));
    QVERIFY(tile->ringShare() > 0.4);

    tile->tap();
    QCOMPARE(player.mode(path), AirCirclePlayer::Mode::Sound);
    QCOMPARE(cancelled.size(), 0);
    tile->tap();
    QCOMPARE(player.mode(path), AirCirclePlayer::Mode::Paused);
    QCOMPARE(cancelled.size(), 0);
    player.stopAll();

    // One that failed in the group (broken): a tap sends it again.
    file.status = ToxFile::BROKEN;
    card->onFileTransferUpdate(file);
    QCOMPARE(tile->actionWords(), AirStrings::fileActionText(Air::FileAction::SendAgain));
    QSignalSpy again(card, &FileTransferWidget::groupFileSentAgain);
    tile->tap();
    QCOMPARE(again.size(), 1);
    QVERIFY(player.mode(path) != AirCirclePlayer::Mode::Sound);
}

/**
 * A file that is not a circle by the rules stays what it is today: an .mp4 with an ordinary id, a
 * circle's id on a .mov, one over the cap, an album's item.
 */
void TestVideoMessage::whatIsNotACircleByTheRulesStaysWhatItWas()
{
    ToxFile ordinary = circleFile(3, QString(), 1600000, 5000, ToxFile::RECEIVING, ToxFile::INITIALIZING);
    ordinary.resumeFileId = QByteArray(32, '\x5D');
    ToxFile mov = circleFile(4, QString(), 1600000, 5000, ToxFile::RECEIVING, ToxFile::INITIALIZING);
    mov.fileName = QStringLiteral("clip.mov");
    const ToxFile large = circleFile(5, QString(), Air::VideoMessage::capBytes + 1, 60000,
                                     ToxFile::RECEIVING, ToxFile::INITIALIZING);
    for (const ToxFile& file : {ordinary, mov, large}) {
        const ChatMessage::Ptr line = entryOf(amina(), file);
        FileTransferWidget* const card = cardOf(*line);
        QVERIFY(card);
        QVERIFY2(!card->isCircle(), qPrintable(file.fileName));
        QVERIFY(!card->circleTile());
        QVERIFY(!line->isCircle());
        // A video of theirs before its bytes, as task 24 shows one.
        QVERIFY(card->showsBoxBeforeBytes());
        QVERIFY(line->bubbleItem() && line->bubbleItem()->fill().alpha() > 0);
    }
    const ToxFile circle = circleFile(6, QString(), 1600000, 5000, ToxFile::RECEIVING, ToxFile::INITIALIZING);
    const ChatMessage::Ptr line = entryOf(amina(), circle);
    QVERIFY(cardOf(*line)->isCircle());
    QVERIFY(!cardOf(*line)->showsBoxBeforeBytes());
}

/**
 * Round, with no bubble: theirs at the start edge, ours at the end edge, in both directions; the
 * meta on a plate at the lower end corner of its square; nothing filled behind it until selected.
 */
void TestVideoMessage::aCircleStandsRoundWithoutABubbleItsMetaOnAPlate()
{
    for (const bool rightToLeft : {false, true}) {
        QGuiApplication::setLayoutDirection(rightToLeft ? Qt::RightToLeft : Qt::LeftToRight);
        for (const bool own : {false, true}) {
            const ToxFile file =
                circleFile(7, QString(), 1600000, 12500,
                           own ? ToxFile::SENDING : ToxFile::RECEIVING, ToxFile::FINISHED);
            const ChatMessage::Ptr line = entryOf(own ? ours() : amina(), file);
            QVERIFY(line->isCircle());
            // Within a run: no name over it.
            line->setAuthorShown(false);
            line->layout(560, QPointF(0, 0));
            const AirBubbleItem* const bubble = line->bubbleItem();
            QVERIFY(bubble);
            QCOMPARE(bubble->fill().alpha(), 0);
            const QRectF square = line->getContent(1)->sceneBoundingRect();
            QCOMPARE(square.size(), QSizeF(Air::VideoMessage::tileSide, Air::VideoMessage::tileSide));
            const bool atTheRight = own != rightToLeft;
            if (atTheRight) {
                QCOMPARE(square.right(), 560.0 - AirTokens::Space::s16);
            } else {
                QCOMPARE(square.left(), qreal(AirTokens::Space::s16));
            }
            const AirBubbleItem* const plate = line->plateItem();
            QVERIFY(plate && plate->isVisible());
            const QRectF meta = plate->box();
            QCOMPARE(meta.bottom(), square.bottom());
            if (rightToLeft) {
                QCOMPARE(meta.left(), square.left());
            } else {
                QCOMPARE(meta.right(), square.right());
            }
            QCOMPARE(line->sceneBoundingRect().height(), qreal(Air::VideoMessage::tileSide));

            // The first of a run of theirs: its name on a plate of the bubble's fill, over it.
            if (!own) {
                line->setAuthorShown(true);
                line->layout(560, QPointF(0, 0));
                QVERIFY(bubble->fill().alpha() > 0);
                const QRectF named = line->getContent(1)->sceneBoundingRect();
                QVERIFY(bubble->box().bottom() + AirTokens::Space::s4 <= named.top() + 0.5);
                QCOMPARE(named.size(), square.size());
            }
        }
    }
    QGuiApplication::setLayoutDirection(Qt::LeftToRight);
}

/** Once here, drawn: its first picture, round, with a play mark; the length on its plate. */
void TestVideoMessage::aCircleThatIsHereShowsItsFirstPicture()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = copyOfFixture(dir, QStringLiteral("circle_1a2b3c4d.mp4"));
    QVERIFY(!path.isEmpty());
    const ToxFile file =
        circleFile(8, path, QFileInfo(path).size(), fixtureMs, ToxFile::RECEIVING, ToxFile::FINISHED);
    const ChatMessage::Ptr line = entryOf(amina(), file);
    FileTransferWidget* const card = cardOf(*line);
    QVERIFY(card && card->isCircle());
    AirCircleTile* const tile = card->circleTile();
    QCOMPARE(tile->path(), path);
    QCOMPARE(tile->plateText(), AirStrings::appDigits(QStringLiteral("0:02")));
    QCOMPARE(tile->actionWords(), AirStrings::text(AirStrings::Text::VideoMessagePlay));
    // The picture is read off the window's thread once the entry is drawn.
    card->grab();
    QTRY_VERIFY_WITH_TIMEOUT(blueOnTile(tile->grab().toImage()), 5000);
}

/**
 * An autoplay is muted and loops, from blue to sand and back to blue; it hands the output nothing,
 * and however often it loops it never takes the unread dot.
 */
void TestVideoMessage::aMutedAutoplayLoopsAndNeverTakesTheDot()
{
    PlayerReset reset;
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = copyOfFixture(dir, QStringLiteral("circle_00000001.mp4"));
    QVERIFY(!path.isEmpty());
    AirCirclePlayer& player = AirCirclePlayer::instance();
    player.setAudio(&audio);
    const QByteArray id = circleId(fixtureMs, 'a');
    player.setAutoplay(path);
    QCOMPARE(player.mode(path), AirCirclePlayer::Mode::Muted);
    QCOMPARE(player.autoplaying(), path);
    QTRY_VERIFY_WITH_TIMEOUT(!player.picture(path).isNull() && blue(player.picture(path)), 3000);
    QTRY_VERIFY_WITH_TIMEOUT(sand(player.picture(path)), 3000);
    // Looped: blue again.
    QTRY_VERIFY_WITH_TIMEOUT(blue(player.picture(path)), 3000);
    QCOMPARE(player.mode(path), AirCirclePlayer::Mode::Muted);
    QVERIFY(KeptSink::heard.empty());
    QVERIFY(!player.isPlayed(id));
    QVERIFY(playedIds().isEmpty());
    player.setAutoplay(QString());
    QCOMPARE(player.mode(path), AirCirclePlayer::Mode::Rest);
}

/**
 * KHANDAQ (task 26, 08.12.2026, the hand pass across the clients): played with sound through an
 * output that queues as OpenAL does (16 buffers a source), the whole sound of the file is heard,
 * nothing dropped, and it ends with the picture. It was handed a piece at each tick of 15 ms: the
 * queue was full in a fifth of a second and about 0.8 s of the first second was dropped.
 */
void TestVideoMessage::itsSoundGoesWholeAndInStepWithThePictureThroughOpenALsQueue()
{
    PlayerReset reset;
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = copyOfFixture(dir, QStringLiteral("circle_1a2b3c4d.mp4"));
    QVERIFY(!path.isEmpty());
    AirCirclePlayer& player = AirCirclePlayer::instance();
    player.setAudio(&audio);
    KeptSink::resetOpenAL(true);
    const ToxFile file =
        circleFile(9, path, QFileInfo(path).size(), fixtureMs, ToxFile::RECEIVING, ToxFile::FINISHED);
    const ChatMessage::Ptr line = entryOf(amina(), file);
    FileTransferWidget* const card = cardOf(*line);
    QVERIFY(card && card->isCircle());
    QSignalSpy ended(&player, &AirCirclePlayer::playedToEnd);

    card->circleTile()->tap();
    QTRY_COMPARE_WITH_TIMEOUT(ended.size(), 1, 6000);
    const qint64 pictureEndedUs = KeptSink::playing.nsecsElapsed() / 1000;
    // Nothing dropped: the whole tone of the fixture, 2 s at 48 kHz (its AAC priming aside).
    QCOMPARE(KeptSink::droppedSamples, qint64{0});
    const qint64 heardMs = static_cast<qint64>(KeptSink::heard.size()) * 1000 / 48000;
    QVERIFY2(heardMs >= fixtureMs - 50 && heardMs <= fixtureMs + 50, qPrintable(QString::number(heardMs)));
    // In step with the picture: the last sound ends when the picture does, within a tick or two.
    const qint64 soundEndedUs = KeptSink::playedToUs;
    QVERIFY2(qAbs(soundEndedUs - pictureEndedUs) <= 150000,
             qPrintable(QStringLiteral("sound ended at %1 ms, the picture at %2 ms")
                            .arg(soundEndedUs / 1000)
                            .arg(pictureEndedUs / 1000)));
    KeptSink::resetOpenAL(false);
}

/**
 * A tap plays it from the start with sound: it grows to 320 (at once with reduced motion), the
 * ring runs and the time left counts down; a second tap pauses where it is, a third goes on. Heard
 * to its end it shrinks back, and the dot of one of theirs goes, here only.
 */
void TestVideoMessage::aTapPlaysWithSoundGrowsRunsTheRingAndPauses()
{
    PlayerReset reset;
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = copyOfFixture(dir, QStringLiteral("circle_1a2b3c4d.mp4"));
    QVERIFY(!path.isEmpty());
    AirCirclePlayer& player = AirCirclePlayer::instance();
    player.setAudio(&audio);
    const ToxFile file =
        circleFile(9, path, QFileInfo(path).size(), fixtureMs, ToxFile::RECEIVING, ToxFile::FINISHED);
    const ChatMessage::Ptr line = entryOf(amina(), file);
    FileTransferWidget* const card = cardOf(*line);
    QVERIFY(card && card->isCircle());
    AirCircleTile* const tile = card->circleTile();
    QVERIFY(tile->showsUnreadDot());
    QSignalSpy grew(card, &FileTransferWidget::heightChanged);
    QSignalSpy ended(&player, &AirCirclePlayer::playedToEnd);

    tile->tap();
    QCOMPARE(player.mode(path), AirCirclePlayer::Mode::Sound);
    QTRY_COMPARE_WITH_TIMEOUT(tile->side(), Air::VideoMessage::grownSide, 2000);
    QCOMPARE(card->heightForWidth(560), Air::VideoMessage::grownSide);
    QTRY_VERIFY_WITH_TIMEOUT(!grew.isEmpty(), 2000);
    QTRY_VERIFY_WITH_TIMEOUT(tile->ringShare() > 0.1, 3000);
    QCOMPARE(tile->actionWords(), AirStrings::text(AirStrings::Text::VoicePause));
    // The sound of the file at its own rate: the tone, not silence.
    QTRY_VERIFY_WITH_TIMEOUT(!KeptSink::heard.empty(), 2000);
    QCOMPARE(KeptSink::heardRate, 48000);
    int loudest = 0;
    for (const int16_t sample : KeptSink::heard) {
        loudest = qMax(loudest, qAbs(static_cast<int>(sample)));
    }
    QVERIFY2(loudest > 3000, qPrintable(QString::number(loudest)));
    QVERIFY(tile->plateText() == AirStrings::durationText(2) || tile->plateText() == AirStrings::durationText(1));

    // Paused: where it stands, grown, the ring kept.
    tile->tap();
    QCOMPARE(player.mode(path), AirCirclePlayer::Mode::Paused);
    const double at = tile->ringShare();
    QTest::qWait(300);
    QCOMPARE(tile->ringShare(), at);
    QCOMPARE(tile->side(), Air::VideoMessage::grownSide);
    QVERIFY(tile->showsUnreadDot());
    // On from there, to the end.
    tile->tap();
    QCOMPARE(player.mode(path), AirCirclePlayer::Mode::Sound);
    QTRY_COMPARE_WITH_TIMEOUT(ended.size(), 1, 4000);
    QCOMPARE(player.mode(path), AirCirclePlayer::Mode::Rest);
    QTRY_COMPARE_WITH_TIMEOUT(tile->side(), Air::VideoMessage::tileSide, 2000);
    QVERIFY(!tile->showsUnreadDot());
    QVERIFY(playedIds().contains(file.resumeFileId));
    // A screen reader no longer hears that it was not played.
    QVERIFY(!card->accessibleName().contains(
        AirStrings::text(AirStrings::Text::VideoMessageNotPlayed)));
}

/** At most one autoplays; playing one with sound stops the other. */
void TestVideoMessage::oneCircleAutoplaysAtATime()
{
    PlayerReset reset;
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString first = copyOfFixture(dir, QStringLiteral("circle_00000002.mp4"));
    const QString second = copyOfFixture(dir, QStringLiteral("circle_00000003.mp4"));
    QVERIFY(!first.isEmpty() && !second.isEmpty());
    AirCirclePlayer& player = AirCirclePlayer::instance();
    player.setAudio(&audio);
    player.setAutoplay(first);
    player.setAutoplay(second);
    QCOMPARE(player.mode(first), AirCirclePlayer::Mode::Rest);
    QCOMPARE(player.mode(second), AirCirclePlayer::Mode::Muted);
    QCOMPARE(player.autoplaying(), second);
    player.toggle(first, circleId(fixtureMs, 'b'), true);
    QCOMPARE(player.mode(first), AirCirclePlayer::Mode::Sound);
    QCOMPARE(player.mode(second), AirCirclePlayer::Mode::Rest);
    // While one plays with sound, none autoplays.
    player.setAutoplay(second);
    QCOMPARE(player.mode(second), AirCirclePlayer::Mode::Rest);
    QVERIFY(player.autoplaying().isEmpty());
}

/** Scrolled out of view, a circle that plays stops and shrinks back. */
void TestVideoMessage::aCircleScrolledAwayStops()
{
    PlayerReset reset;
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = copyOfFixture(dir, QStringLiteral("circle_1a2b3c4d.mp4"));
    AirCirclePlayer& player = AirCirclePlayer::instance();
    player.setAudio(&audio);
    const ToxFile file =
        circleFile(10, path, QFileInfo(path).size(), fixtureMs, ToxFile::RECEIVING, ToxFile::FINISHED);
    const ChatMessage::Ptr line = entryOf(amina(), file);
    FileTransferWidget* const card = cardOf(*line);
    QVERIFY(card && card->isCircle());
    card->circleTile()->tap();
    QCOMPARE(player.mode(path), AirCirclePlayer::Mode::Sound);
    line->getContent(1)->visibilityChanged(false);
    QCOMPARE(player.mode(path), AirCirclePlayer::Mode::Rest);
    QTRY_COMPARE_WITH_TIMEOUT(card->circleTile()->side(), Air::VideoMessage::tileSide, 2000);
    QVERIFY(!playedIds().contains(file.resumeFileId));
}

/**
 * KHANDAQ (13.12.2026): a circle that stops lets go of its file, at once or when the read under
 * way ends, and one released lets go of it at once, so it can be removed. The result of the last
 * read kept its reader, and with it the file, open after the circle stopped: Windows removes no
 * file that is open, and a circle deleted in its preview stayed on the disk.
 */
void TestVideoMessage::aCircleThatStopsLetsGoOfItsFile()
{
    PlayerReset reset;
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = copyOfFixture(dir, QStringLiteral("circle_1a2b3c4d.mp4"));
    QVERIFY(!path.isEmpty());
    AirCirclePlayer& player = AirCirclePlayer::instance();
    player.setAudio(&audio);
    const ToxFile file =
        circleFile(11, path, QFileInfo(path).size(), fixtureMs, ToxFile::RECEIVING, ToxFile::FINISHED);
    const ChatMessage::Ptr line = entryOf(amina(), file);
    FileTransferWidget* const card = cardOf(*line);
    QVERIFY(card && card->isCircle());

    card->circleTile()->tap();
    QTRY_VERIFY(!player.picture(path).isNull());
    // While it plays its file is open, which the check sees.
    QVERIFY(openHere(path));
    player.stop(path);
    QCOMPARE(player.mode(path), AirCirclePlayer::Mode::Rest);
    QTRY_VERIFY(!openHere(path));

    // Released while its first read is under way, as a preview deleted at once: when release
    // returns nothing holds the file.
    for (int round = 0; round < 5; ++round) {
        card->circleTile()->tap();
        QCOMPARE(player.mode(path), AirCirclePlayer::Mode::Sound);
        player.release(path);
        QCOMPARE(player.mode(path), AirCirclePlayer::Mode::Rest);
        QVERIFY2(!openHere(path), qPrintable(QStringLiteral("round %1").arg(round)));
    }
    QVERIFY(QFile::remove(path));
}

/**
 * KHANDAQ (13.12.2026): a circle let go while its long sound is read waits for none of it. The
 * first read of a circle that plays with sound decodes the whole sound; release() waited for that
 * read, and a circle deleted waited as long. The read is cancelled at its next packet of sound or
 * picture now, and release() waits for its end a few milliseconds at most. A stop cancels it too.
 * KHANDAQ (27.12.2026): a fast computer read the ten minutes whole in 123 to 149 ms, under the
 * 150 ms the case needs to show a wait. 20 microseconds after each packet (the ten minutes are
 * 28,125 packets of 1,024 samples) make the read last over half a second at any speed, and a cancel
 * still ends it at its next packet.
 */
void TestVideoMessage::aCircleLetGoWhileItsLongSoundIsReadWaitsForNoneOfIt()
{
    PlayerReset reset;
    const PacketLinger linger(20);
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    // A second of a grey picture and ten minutes of a tone.
    constexpr int side = Air::VideoMessage::sidePx;
    const std::vector<uint8_t> luma(static_cast<size_t>(side * side), 128);
    const std::vector<uint8_t> chroma(static_cast<size_t>(side * side / 4), 128);
    AirCircleEncoder::VideoTrack track;
    for (int i = 0; i < 30; ++i) {
        QVERIFY(track.add(luma.data(), side, chroma.data(), side / 2, chroma.data(), side / 2));
    }
    QVERIFY(track.finish());
    constexpr double pi = 3.14159265358979323846;
    std::vector<int16_t> tone(static_cast<size_t>(48000) * 600);
    for (size_t index = 0; index < tone.size(); ++index) {
        const double phase = 2.0 * pi * 440.0 * static_cast<double>(index) / 48000.0;
        tone[index] = static_cast<int16_t>(6000.0 * std::sin(phase));
    }
    const QString path = dir.filePath(QStringLiteral("circle_5ea7c1e5.mp4"));
    QCOMPARE(AirCircleEncoder::write(track.take(), tone, 48000, path),
             AirCircleEncoder::Outcome::Written);
    // Read whole, its sound takes longer than a deletion may: the case would show no wait
    // otherwise.
    QElapsedTimer whole;
    whole.start();
    AirVoiceDecoder::Pcm pcm;
    QVERIFY(AirVoiceDecoder::decode(path, &pcm));
    const qint64 wholeMs = whole.elapsed();
    QVERIFY2(wholeMs > 150, qPrintable(QString::number(wholeMs)));
    // 100 ms at most, or a thirtieth of the whole read where it takes longer than 3 s (a machine
    // emulated and loaded): never the whole of it.
    const qint64 boundMs = qMax<qint64>(100, wholeMs / 30);
    const auto letGoAt = [&path, wholeMs](const QElapsedTimer& since) {
        while (openHere(path) && since.elapsed() < 2 * wholeMs) {
            QTest::qWait(5);
        }
        return since.elapsed();
    };

    AirCirclePlayer& player = AirCirclePlayer::instance();
    player.setAudio(&audio);
    // Its tag says a minute, the longest a circle is; the sound in the file is longer still.
    const ToxFile file = circleFile(12, path, QFileInfo(path).size(), Air::VideoMessage::maxMs,
                                    ToxFile::RECEIVING, ToxFile::FINISHED);
    const ChatMessage::Ptr line = entryOf(amina(), file);
    FileTransferWidget* const card = cardOf(*line);
    QVERIFY(card && card->isCircle());
    for (int round = 0; round < 3; ++round) {
        card->circleTile()->tap();
        QCOMPARE(player.mode(path), AirCirclePlayer::Mode::Sound);
        // Its first read, with the whole sound, is under way: it holds the file (right after the
        // tap it may not yet).
        QTRY_VERIFY_WITH_TIMEOUT(openHere(path), 20000);
        QElapsedTimer released;
        released.start();
        player.release(path);
        const qint64 tookMs = released.elapsed();
        const qint64 letGoMs = letGoAt(released);
        QVERIFY2(tookMs <= boundMs && letGoMs <= boundMs,
                 qPrintable(QStringLiteral("round %1: release %2 ms, let go at %3 ms, of %4")
                                .arg(round)
                                .arg(tookMs)
                                .arg(letGoMs)
                                .arg(wholeMs)));
    }

    // Stopped while its sound is read: let go as soon as the read stops.
    card->circleTile()->tap();
    QTRY_VERIFY_WITH_TIMEOUT(openHere(path), 20000);
    QElapsedTimer stopped;
    stopped.start();
    player.stop(path);
    const qint64 letGoMs = letGoAt(stopped);
    QVERIFY2(letGoMs <= boundMs,
             qPrintable(QStringLiteral("%1 ms of %2").arg(letGoMs).arg(wholeMs)));
    QVERIFY(QFile::remove(path));
}

/**
 * A circle whose file is no video this build plays stays at rest, its first picture or none, and no
 * transcript asks for it to autoplay again; a tap tries it again.
 */
void TestVideoMessage::aFileThatDoesNotPlayIsNotAskedForAgain()
{
    PlayerReset reset;
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("circle_0badf11e.mp4"));
    QFile broken(path);
    QVERIFY(broken.open(QIODevice::WriteOnly));
    broken.write(QByteArrayLiteral("not a video"));
    broken.close();
    AirCirclePlayer& player = AirCirclePlayer::instance();
    QSignalSpy modes(&player, &AirCirclePlayer::modeChanged);
    player.setAutoplay(path);
    QTRY_COMPARE_WITH_TIMEOUT(player.mode(path), AirCirclePlayer::Mode::Rest, 3000);
    const int seen = modes.size();
    player.setAutoplay(path);
    QCOMPARE(player.mode(path), AirCirclePlayer::Mode::Rest);
    QTest::qWait(200);
    QCOMPARE(modes.size(), seen);
    player.toggle(path, circleId(fixtureMs, 'd'), true);
    QCOMPARE(player.mode(path), AirCirclePlayer::Mode::Sound);
    QTRY_COMPARE_WITH_TIMEOUT(player.mode(path), AirCirclePlayer::Mode::Rest, 3000);
}

/**
 * In a transcript on screen the circle nearest the end of the log that is here and at least half in
 * view autoplays, in an active window only; none with reduced motion or a power saver.
 */
void TestVideoMessage::theTranscriptAutoplaysTheNearestToTheEndOnlyWhenItMay()
{
    PlayerReset reset;
    askAsTheTestSays();
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString older = copyOfFixture(dir, QStringLiteral("circle_0000000a.mp4"));
    const QString newer = copyOfFixture(dir, QStringLiteral("circle_0000000b.mp4"));
    QVERIFY(!older.isEmpty() && !newer.isEmpty());
    uint8_t bytes[ToxPk::size];
    std::fill(std::begin(bytes), std::end(bytes), uint8_t{0x11});
    const ToxPk aminaKey(bytes);
    FriendList friends;
    GroupList groups;
    friends.addFriend(1, aminaKey, *settings)->setName(QStringLiteral("Amina"));
    SessionChatLog log(*core, friends, groups);
    for (const QString& path : {older, newer}) {
        ToxFile file = circleFile(path == older ? 11 : 12, path, QFileInfo(path).size(), fixtureMs,
                                  ToxFile::RECEIVING, ToxFile::INITIALIZING);
        file.friendId = 1;
        log.onFileUpdated(aminaKey, file);
        file.status = ToxFile::FINISHED;
        log.onFileUpdated(aminaKey, file);
    }
    // In a window of its own, as the main window holds the chat that is open.
    QWidget window;
    window.resize(560, 900);
    ChatWidget transcript(log, *core, *documents, *smileys, *settings, style, messages, &window,
                          ChatWidget::Kind::Person);
    transcript.resize(560, 900);
    window.show();
    QVERIFY(QTest::qWaitForWindowExposed(&window));
    window.activateWindow();
    QVERIFY(QTest::qWaitForWindowActive(&window));
    AirCirclePlayer& player = AirCirclePlayer::instance();
    QTRY_COMPARE_WITH_TIMEOUT(player.autoplaying(), newer, 5000);
    QCOMPARE(player.mode(older), AirCirclePlayer::Mode::Rest);
    // Its dot stays while it autoplays, a loop and more: only a play with sound to its end takes it.
    AirCircleTile* newerTile = nullptr;
    for (const ChatLine::Ptr& line : transcript.spokenLines()) {
        FileTransferWidget* const card = line ? cardOf(*line) : nullptr;
        if (card && card->circlePath() == newer) {
            newerTile = card->circleTile();
        }
    }
    QVERIFY(newerTile);
    QVERIFY(newerTile->showsUnreadDot());
    QTest::qWait(static_cast<int>(fixtureMs) + 500);
    QCOMPARE(player.autoplaying(), newer);
    QVERIFY(newerTile->showsUnreadDot());
    QVERIFY(playedIds().isEmpty());

    // Another window in front: none.
    QWidget front;
    front.resize(200, 200);
    front.show();
    front.activateWindow();
    QVERIFY(QTest::qWaitForWindowActive(&front));
    QTRY_VERIFY_WITH_TIMEOUT(player.autoplaying().isEmpty(), 3000);
    front.hide();
    window.activateWindow();
    QVERIFY(QTest::qWaitForWindowActive(&window));
    QTRY_COMPARE_WITH_TIMEOUT(player.autoplaying(), newer, 3000);

    // Less motion, or less power, asked of the system: none.
    for (const bool motion : {true, false}) {
        asked().reducedMotion = motion;
        asked().powerSaver = !motion;
        // What the system asks of the look comes as a change of the style: the choice is made again.
        emit AirStyle::instance().changed();
        QTRY_VERIFY2_WITH_TIMEOUT(player.autoplaying().isEmpty(),
                                  motion ? "reduced motion" : "a power saver", 3000);
        asked() = AirCirclePlayer::SystemAsks();
        emit AirStyle::instance().changed();
        QTRY_COMPARE_WITH_TIMEOUT(player.autoplaying(), newer, 3000);
    }

    // The conversation left for another in the same window, which stays in front: its circle stops.
    transcript.hide();
    QVERIFY(window.isActiveWindow());
    QTRY_VERIFY_WITH_TIMEOUT(player.autoplaying().isEmpty(), 3000);
    QTest::qWait(300);
    QVERIFY(player.autoplaying().isEmpty());
}

/**
 * The chat list says "Video message, 0:12", in a group after who sent it; a reply quotes a circle
 * round, as "Video message", whatever words its head carries.
 */
void TestVideoMessage::theChatListAndAReplySayVideoMessage()
{
    const QByteArray id = circleId(12500, 'c');
    QCOMPARE(AirStrings::fileRowWords(QStringLiteral("circle_1a2b3c4d.mp4"), 1600000, id),
             QStringLiteral("Video message, 0:12"));
    QCOMPARE(AirStrings::groupRowWords(AirStrings::fileRowWords(QStringLiteral("circle_1a2b3c4d.mp4"),
                                                                1600000, id),
                                       QStringLiteral("Amina"), QString(64, QLatin1Char('A'))),
             Names::isolate(QStringLiteral("Amina")) + QStringLiteral(": Video message, 0:12"));
    // An .mp4 with an ordinary id is the video it is.
    QCOMPARE(AirStrings::fileRowWords(QStringLiteral("circle_1a2b3c4d.mp4"), 1600000,
                                      QByteArray(32, '\x5D')),
             QStringLiteral("Video"));

    // A reply in a transcript to a circle of theirs.
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = copyOfFixture(dir, QStringLiteral("circle_1a2b3c4d.mp4"));
    uint8_t bytes[ToxPk::size];
    std::fill(std::begin(bytes), std::end(bytes), uint8_t{0x22});
    const ToxPk aminaKey(bytes);
    const ToxPk self = core->getSelfPublicKey();
    FriendList friends;
    GroupList groups;
    friends.addFriend(2, aminaKey, *settings)->setName(QStringLiteral("Amina"));
    SessionChatLog log(*core, friends, groups);
    ToxFile file = circleFile(13, path, QFileInfo(path).size(), fixtureMs, ToxFile::RECEIVING,
                              ToxFile::INITIALIZING);
    file.friendId = 2;
    log.onFileUpdated(aminaKey, file);
    file.status = ToxFile::FINISHED;
    log.onFileUpdated(aminaKey, file);
    const ChatLogItem& circleItem = log.at(log.getFirstIdx());
    Air::ReplyMeta head;
    head.localId = ChatWidget::replyLocalId(circleItem);
    head.authorKey = aminaKey.toString();
    head.timeMs = circleItem.getTimestamp().toMSecsSinceEpoch();
    head.authorName = QStringLiteral("Amina");
    // The words of the phone that answered, in its own language.
    head.words = QStringLiteral("Видеосообщение");
    Message reply;
    reply.content = Air::replyHead(head) + QStringLiteral("Lovely");
    reply.isAction = false;
    reply.timestamp = circleItem.getTimestamp().addSecs(30);
    log.onMessageReceived(self, reply);
    ChatWidget transcript(log, *core, *documents, *smileys, *settings, style, messages, nullptr,
                          ChatWidget::Kind::Person);
    transcript.resize(560, 900);
    transcript.show();
    QVERIFY(QTest::qWaitForWindowExposed(&transcript));
    const auto quoteOfReply = [&transcript]() -> AirQuote* {
        const std::vector<ChatLine::Ptr> lines = transcript.spokenLines();
        for (const ChatLine::Ptr& line : lines) {
            for (int column = 0; line && column < line->getColumnCount(); ++column) {
                auto* const quote = qobject_cast<AirQuote*>(line->getContent(column));
                if (quote && quote->boundingRect().height() > 0) {
                    return quote;
                }
            }
        }
        return nullptr;
    };
    QTRY_VERIFY_WITH_TIMEOUT(quoteOfReply() != nullptr, 3000);
    AirQuote* const quote = quoteOfReply();
    QVERIFY(quote->quotesCircle());
    QVERIFY2(quote->getSpokenText().contains(QStringLiteral("Video message")),
             qPrintable(quote->getSpokenText()));
    QVERIFY(quote->boundingRect().height() >= Air::VideoMessage::quoteSide + 8);
}

/**
 * KHANDAQ (MED-19, 14.12.2026): a circle of ours that waits has the clock on the plate of its time,
 * as a text that waits: in a group while it waits in the queue for a member or for our own node
 * (PAUSED: FileNote::WaitsMembers, WaitsOwnNode), the clock of transit, and nothing once it goes or
 * went, a group file having no receipt; with a person while they have not taken it yet
 * (FileNote::WaitsAccept), as a file of ours there always had. A circle of a member, and a file of
 * ours that is not a circle (its own line says it waits), have no mark.
 */
void TestVideoMessage::aCircleOfOursThatWaitsHasTheClockOnThePlateOfItsTime()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = copyOfFixture(dir, QStringLiteral("circle_1a2b3c4e.mp4"));
    QVERIFY(!path.isEmpty());
    uint8_t bytes[ToxPk::size];
    std::fill(std::begin(bytes), std::end(bytes), uint8_t{0x33});
    const ToxPk bilalKey(bytes);
    const ToxPk self = core->getSelfPublicKey();
    FriendList friends;
    GroupList groups;
    SessionChatLog log(*core, friends, groups);
    // Each made by its offer (INITIALIZING), as the log takes a file, then waiting.
    ToxFile ours = circleFile(31, path, QFileInfo(path).size(), fixtureMs, ToxFile::SENDING,
                              ToxFile::INITIALIZING);
    ToxFile theirs =
        circleFile(32, QString(), 1600000, 8000, ToxFile::RECEIVING, ToxFile::INITIALIZING);
    ToxFile paper(33, 0, QStringLiteral("notes.pdf"), path, 4000, ToxFile::SENDING);
    paper.resumeFileId = QByteArray(32, '\x5D');
    for (const std::pair<ToxPk, ToxFile*>& one :
         {std::make_pair(self, &ours), std::make_pair(bilalKey, &theirs),
          std::make_pair(self, &paper)}) {
        log.onFileUpdated(one.first, *one.second);
        one.second->status = ToxFile::PAUSED;
        log.onFileUpdated(one.first, *one.second);
    }
    ChatWidget transcript(log, *core, *documents, *smileys, *settings, style, messages, nullptr,
                          ChatWidget::Kind::Group);
    transcript.resize(560, 900);
    transcript.show();
    QVERIFY(QTest::qWaitForWindowExposed(&transcript));
    // The mark of the line whose file is number, or null where it has none.
    const auto markOf = [&transcript](uint32_t number) -> AirMark* {
        for (const ChatLine::Ptr& line : transcript.spokenLines()) {
            FileTransferWidget* const card = line ? cardOf(*line) : nullptr;
            if (card && card->file().fileNum == number) {
                return qobject_cast<AirMark*>(line->getContent(3));
            }
        }
        return nullptr;
    };
    QTRY_VERIFY_WITH_TIMEOUT(markOf(31) != nullptr, 3000);
    QCOMPARE(markOf(31)->getStatus(), Air::EntryStatus::Transit);
    QVERIFY(markOf(31)->isShown());
    QVERIFY(!markOf(32));
    QVERIFY(!markOf(33));

    // It goes: no mark; it waits again (the member left before all of it went): the clock; it went:
    // none.
    for (const std::pair<ToxFile::FileStatus, bool>& step :
         {std::make_pair(ToxFile::TRANSMITTING, false), std::make_pair(ToxFile::PAUSED, true),
          std::make_pair(ToxFile::FINISHED, false)}) {
        ours.status = step.first;
        log.onFileUpdated(self, ours);
        QTRY_COMPARE_WITH_TIMEOUT(markOf(31)->isShown(), step.second, 3000);
        QCOMPARE(markOf(31)->getStatus(),
                 step.second ? Air::EntryStatus::Transit : Air::EntryStatus::None);
    }

    // With a person, one they have not taken yet: a clock, as a file of ours there.
    uint8_t aminaBytes[ToxPk::size];
    std::fill(std::begin(aminaBytes), std::end(aminaBytes), uint8_t{0x34});
    const ToxPk aminaKey(aminaBytes);
    friends.addFriend(3, aminaKey, *settings)->setName(QStringLiteral("Amina"));
    SessionChatLog personLog(*core, friends, groups);
    ToxFile offered = circleFile(34, path, QFileInfo(path).size(), fixtureMs, ToxFile::SENDING,
                                 ToxFile::INITIALIZING);
    offered.friendId = 3;
    personLog.onFileUpdated(self, offered);
    ChatWidget person(personLog, *core, *documents, *smileys, *settings, style, messages, nullptr,
                      ChatWidget::Kind::Person);
    person.resize(560, 900);
    person.show();
    QVERIFY(QTest::qWaitForWindowExposed(&person));
    const auto offeredMarkOf = [&person]() -> AirMark* {
        for (const ChatLine::Ptr& line : person.spokenLines()) {
            FileTransferWidget* const card = line ? cardOf(*line) : nullptr;
            if (card && card->isCircle()) {
                return qobject_cast<AirMark*>(line->getContent(3));
            }
        }
        return nullptr;
    };
    QTRY_VERIFY_WITH_TIMEOUT(offeredMarkOf() != nullptr, 3000);
    AirMark* const offeredMark = offeredMarkOf();
    QVERIFY(offeredMark->isShown());
    QVERIFY(offeredMark->getStatus() == Air::EntryStatus::Transit
            || offeredMark->getStatus() == Air::EntryStatus::Sending);
}

/**
 * One element for a screen reader: "Video message, 0:12, from Amina, Not played yet" for one of
 * theirs, "Video message, 0:12" for ours, with no author said before it.
 */
void TestVideoMessage::aScreenReaderHearsOneElement()
{
    const ToxFile theirs =
        circleFile(14, QString(), 1600000, 12500, ToxFile::RECEIVING, ToxFile::INITIALIZING);
    const ChatMessage::Ptr line = entryOf(amina(), theirs);
    FileTransferWidget* const card = cardOf(*line);
    QVERIFY(card);
    QVERIFY2(card->accessibleName().startsWith(
                 QStringLiteral("Video message, 0:12, from %1, Not played yet")
                     .arg(Names::isolate(QStringLiteral("Amina")))),
             qPrintable(card->accessibleName()));
    QCOMPARE(card->circleTile()->accessibleName(), card->accessibleName());
    // The entry says its time too, and no name before it: the circle names who sent it.
    const QString spoken = static_cast<ChatMessage*>(line.get())->spokenText();
    QVERIFY2(spoken.contains(card->accessibleName()), qPrintable(spoken));
    QVERIFY2(!spoken.startsWith(Names::isolate(QStringLiteral("Amina"))), qPrintable(spoken));

    const ToxFile mine =
        circleFile(15, QString(), 1600000, 12500, ToxFile::SENDING, ToxFile::FINISHED);
    const ChatMessage::Ptr ourLine = entryOf(ours(), mine);
    QVERIFY2(cardOf(*ourLine)->accessibleName().startsWith(QStringLiteral("Video message, 0:12")),
             qPrintable(cardOf(*ourLine)->accessibleName()));
    QVERIFY(!cardOf(*ourLine)->accessibleName().contains(QStringLiteral("from")));
    QVERIFY(!cardOf(*ourLine)->circleTile()->showsUnreadDot());
}

/**
 * With KHANDAQ_CIRCLE_SHOTS naming a folder: a conversation with circles of theirs and ours (one
 * before its bytes with its dot, one autoplaying, then one playing with sound and its ring), a reply
 * quoting a circle, and the chat list's line; in English and Arabic, light and dark.
 */
void TestVideoMessage::circleShots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_CIRCLE_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_CIRCLE_SHOTS names no folder");
    }
    QVERIFY(QDir().mkpath(folder));
    PlayerReset reset;
    askAsTheTestSays();
    AirCirclePlayer& player = AirCirclePlayer::instance();
    player.setAudio(&audio);
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString theirsPath = copyOfFixture(dir, QStringLiteral("circle_5d0f7a1c.mp4"));
    const QString oursPath = copyOfFixture(dir, QStringLiteral("circle_9f3e2b11.mp4"));
    QVERIFY(!theirsPath.isEmpty() && !oursPath.isEmpty());
    uint8_t bytes[ToxPk::size];
    std::fill(std::begin(bytes), std::end(bytes), uint8_t{0x33});
    const ToxPk aminaKey(bytes);
    const ToxPk self = core->getSelfPublicKey();
    const QDateTime start = QDateTime::currentDateTime().addSecs(-600);

    for (const QString& language : {QStringLiteral("en"), QStringLiteral("ar")}) {
        Translator::translate(language);
        QGuiApplication::setLayoutDirection(language == QLatin1String("ar") ? Qt::RightToLeft
                                                                            : Qt::LeftToRight);
        for (const bool dark : {false, true}) {
            settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
            AirStyle::instance().follow(*settings, style, nullptr);
            playedIds().clear();
            FriendList friends;
            GroupList groups;
            friends.addFriend(3, aminaKey, *settings)->setName(QStringLiteral("Amina"));
            SessionChatLog log(*core, friends, groups);
            Message hello;
            hello.content = QStringLiteral("Salam! Look at the sea today");
            hello.isAction = false;
            hello.timestamp = start;
            log.onMessageReceived(aminaKey, hello);
            // Theirs before its bytes: its length, its size, Download, the dot.
            ToxFile waiting = circleFile(21, QString(), 1662500, 12500, ToxFile::RECEIVING,
                                         ToxFile::INITIALIZING);
            waiting.friendId = 3;
            log.onFileUpdated(aminaKey, waiting);
            // Ours, sent and here.
            ToxFile mine = circleFile(22, oursPath, QFileInfo(oursPath).size(), fixtureMs,
                                      ToxFile::SENDING, ToxFile::INITIALIZING);
            mine.friendId = 3;
            log.onFileUpdated(self, mine);
            mine.status = ToxFile::FINISHED;
            log.onFileUpdated(self, mine);
            // Theirs, here: it autoplays, the nearest to the end.
            ToxFile here = circleFile(23, theirsPath, QFileInfo(theirsPath).size(), fixtureMs,
                                      ToxFile::RECEIVING, ToxFile::INITIALIZING);
            here.friendId = 3;
            log.onFileUpdated(aminaKey, here);
            here.status = ToxFile::FINISHED;
            log.onFileUpdated(aminaKey, here);
            // Our reply to that circle.
            const ChatLogItem& circleItem = log.at(log.getNextIdx() - 1);
            Air::ReplyMeta head;
            head.localId = ChatWidget::replyLocalId(circleItem);
            head.authorKey = aminaKey.toString();
            head.timeMs = circleItem.getTimestamp().toMSecsSinceEpoch();
            head.authorName = QStringLiteral("Amina");
            head.words = AirStrings::text(AirStrings::Text::VideoMessage);
            Message reply;
            reply.content = Air::replyHead(head) + QStringLiteral("MashaAllah, beautiful");
            reply.isAction = false;
            reply.timestamp = circleItem.getTimestamp().addSecs(20);
            log.onMessageReceived(self, reply);

            ChatWidget transcript(log, *core, *documents, *smileys, *settings, style, messages,
                                  nullptr, ChatWidget::Kind::Person);
            transcript.resize(560, 1180);
            transcript.show();
            QVERIFY(QTest::qWaitForWindowExposed(&transcript));
            transcript.activateWindow();
            QVERIFY(QTest::qWaitForWindowActive(&transcript));
            QTRY_COMPARE_WITH_TIMEOUT(player.autoplaying(), theirsPath, 5000);
            // A picture of its second second, the sand.
            QTRY_VERIFY_WITH_TIMEOUT(sand(player.picture(theirsPath)), 4000);
            const QString name = QStringLiteral("%1-%2").arg(language,
                                                             dark ? QStringLiteral("dark")
                                                                  : QStringLiteral("light"));
            QVERIFY(transcript.grab().save(
                QDir(folder).filePath(QStringLiteral("conversation-autoplay-%1.png").arg(name))));

            // Played with sound: grown, the ring, the time left.
            ChatLine::Ptr circleLine;
            for (const ChatLine::Ptr& line : transcript.spokenLines()) {
                FileTransferWidget* const card = line ? cardOf(*line) : nullptr;
                if (card && card->circlePath() == theirsPath) {
                    circleLine = line;
                }
            }
            QVERIFY(circleLine);
            cardOf(*circleLine)->circleTile()->tap();
            QTRY_COMPARE_WITH_TIMEOUT(player.mode(theirsPath), AirCirclePlayer::Mode::Sound, 2000);
            QTRY_VERIFY_WITH_TIMEOUT(cardOf(*circleLine)->circleTile()->ringShare() > 0.4, 4000);
            player.toggle(theirsPath, QByteArray(), true);
            QCOMPARE(player.mode(theirsPath), AirCirclePlayer::Mode::Paused);
            QTest::qWait(400);
            QVERIFY(transcript.grab().save(
                QDir(folder).filePath(QStringLiteral("conversation-sound-%1.png").arg(name))));
            player.stopAll();

            // The chat list's line.
            Air::Entry row;
            row.id = QStringLiteral("f:") + QString(64, QLatin1Char('3'));
            row.kind = Air::EntryKind::Direct;
            row.title = QStringLiteral("Amina");
            row.reach = Air::Reach::direct();
            row.preview = AirStrings::fileRowWords(here.fileName, static_cast<qint64>(here.progress.getFileSize()),
                                                   here.resumeFileId);
            row.activity = 4000;
            row.tone = 2;
            row.unreadCount = 1;
            row.timeText = AirStrings::appDigits(QStringLiteral("17:05"));
            AirListView list;
            list.resize(352, 90);
            list.show();
            list.setSnapshot(Air::build({row}, {}, {}, Air::Filter::All, QString()), QString());
            QTest::qWait(600);
            const qreal scale = 2;
            QImage image(list.size() * scale, QImage::Format_ARGB32_Premultiplied);
            image.setDevicePixelRatio(scale);
            image.fill(AirStyle::instance().color(AirTokens::Color::Bg));
            QPainter painter(&image);
            list.render(&painter, QPoint(), QRegion(), QWidget::DrawChildren);
            painter.end();
            QVERIFY(image.save(QDir(folder).filePath(QStringLiteral("list-row-%1.png").arg(name))));
        }
    }
    Translator::translate(QStringLiteral("en"));
    QGuiApplication::setLayoutDirection(Qt::LeftToRight);
    settings->setThemeMode(Settings::ThemeMode::Light);
    AirStyle::instance().follow(*settings, style, nullptr);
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
    TestVideoMessage test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "videomessage_test.moc"
