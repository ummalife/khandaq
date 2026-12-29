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

// KHANDAQ (power, 01.12.2026): calls of two nodes of this computer through CoreAV, whose loop rests
// without a call (AvLoop): the sound of each reaches the other whoever called, in a call right
// after another, after one ended as it rang and next to a group call; and the loop rests again
// after. The microphones and the speakers are made up; nothing is recorded and nothing is heard,
// and no node is told of a network beyond the computer.
// KHANDAQ (calls, 04.12.2026): and every call goes on the thread of its CoreAV, in calls one after
// another as well (ToxCallDeleter).

#include "src/core/avloop.h"
#include "src/core/core.h"
#include "src/core/coreav.h"
#include "src/friendlist.h"
#include "src/model/group.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/video/camerasource.h"
#include "src/video/videoframe.h"
#include "src/video/videosource.h"
#include "src/widget/tool/imessageboxmanager.h"

#include "audio/iaudiocontrol.h"
#include "audio/iaudiosink.h"
#include "audio/iaudiosource.h"

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoreidhandler.h"
#include "mock/mockcoresettings.h"
#include "mock/mockgroupquery.h"

extern "C" {
#include <libavutil/frame.h>
#include <libavutil/imgutils.h>
}

#include <QApplication>
#include <QDir>
#include <QFile>
#include <QMutex>
#include <QMutexLocker>
#include <QSet>
#include <QStandardPaths>
#include <QThread>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdlib>
#include <memory>
#include <thread>
#include <tuple>
#include <vector>

namespace {
/** Two nodes find each other through the onion: long on a busy machine. */
constexpr int linkTimeoutMs = 60000;
constexpr int callTimeoutMs = 15000;
/** Half a second of sound. */
constexpr int soundFrames = 25;
constexpr int rate = 48000;
constexpr int frame = rate / 50;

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

/** A microphone that hears a tone and speakers that count what they play; no device of either. */
class MadeUpAudio : public IAudioControl
{
public:
    MadeUpAudio()
        : speaker([this]() { speak(); })
    {
    }

    ~MadeUpAudio() override
    {
        ended = true;
        speaker.join();
    }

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
        return -30;
    }
    qreal maxInputGain() const override
    {
        return 30;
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
        return 1;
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
        return {};
    }
    QStringList inDeviceNames() override
    {
        return {};
    }
    std::unique_ptr<IAudioSink> makeSink() override
    {
        return std::unique_ptr<IAudioSink>(new Sink(*this));
    }
    std::unique_ptr<IAudioSink> makeCallSink() override
    {
        return makeSink();
    }
    std::unique_ptr<IAudioSource> makeSource() override
    {
        std::unique_ptr<Source> source(new Source(*this));
        QMutexLocker locker(&lock);
        sources.insert(source.get());
        return source;
    }

    /** The frames of the other side's tone the speakers played so far. */
    std::atomic<int> heard{0};

    /** KHANDAQ (calls, 04.12.2026): the microphones of calls open now. */
    int openSources()
    {
        QMutexLocker locker(&lock);
        return sources.size();
    }

    /** KHANDAQ (calls, 04.12.2026): the threads the microphones were let go on since the last look. */
    QList<QThread*> takeReleases()
    {
        QMutexLocker locker(&lock);
        QList<QThread*> taken;
        taken.swap(releasedOn);
        return taken;
    }

private:
    class Sink : public IAudioSink
    {
    public:
        explicit Sink(MadeUpAudio& audio_)
            : audio(audio_)
        {
        }
        void playAudioBuffer(const int16_t* data, int samples, unsigned channels,
                             int) const override
        {
            int peak = 0;
            for (int i = 0; i < samples * static_cast<int>(channels); ++i) {
                peak = std::max(peak, std::abs(static_cast<int>(data[i])));
            }
            if (peak > 1000) {
                ++audio.heard;
            }
        }
        void playMono16Sound(const Sound&, const QString&) override {}
        void startLoop() override {}
        void stopLoop() override {}
        operator bool() const override
        {
            return true;
        }
        // No device goes away here, and no sound comes to its end.
        QMetaObject::Connection connectTo_finishedPlaying(QObject*,
                                                          Slot_finishedPlaying) const override
        {
            return QMetaObject::Connection();
        }
        QMetaObject::Connection connectTo_invalidated(QObject*, Slot_invalidated) const override
        {
            return QMetaObject::Connection();
        }

    private:
        MadeUpAudio& audio;
    };

    class Source : public IAudioSource
    {
    public:
        explicit Source(MadeUpAudio& audio_)
            : audio(audio_)
        {
        }
        ~Source() override
        {
            QMutexLocker locker(&audio.lock);
            audio.sources.remove(this);
            audio.releasedOn.append(QThread::currentThread());
        }
        operator bool() const override
        {
            return true;
        }

    private:
        MadeUpAudio& audio;
    };

    /** The audio thread: a frame of the tone every 20 ms, to every listener. */
    void speak()
    {
        std::vector<int16_t> pcm(static_cast<size_t>(frame));
        int64_t at = 0;
        while (!ended) {
            for (int i = 0; i < frame; ++i, ++at) {
                const double angle =
                    2 * 3.14159265358979 * 440 * static_cast<double>(at % rate) / rate;
                pcm[static_cast<size_t>(i)] = static_cast<int16_t>(9000 * std::sin(angle));
            }
            {
                QMutexLocker locker(&lock);
                for (Source* const source : sources) {
                    emit source->frameAvailable(pcm.data(), frame, 1, rate);
                }
            }
            std::this_thread::sleep_for(std::chrono::milliseconds(20));
        }
    }

    QMutex lock;
    QSet<Source*> sources;
    QList<QThread*> releasedOn;
    std::atomic<bool> ended{false};
    std::thread speaker;
};

/**
 * KHANDAQ (CALL-04, 13.12.2026): a camera of made-up pictures, ten a second while it is subscribed,
 * sent from a thread of its own as a device sends from its stream; no device is touched. Each node
 * has one in place of its camera (CameraSource::setStandIn).
 */
class MadeUpCamera : public VideoSource
{
public:
    MadeUpCamera()
        : sender([this]() { send(); })
    {
    }
    ~MadeUpCamera() override
    {
        ended = true;
        sender.join();
    }
    void subscribe() override
    {
        ++subscribers;
    }
    void unsubscribe() override
    {
        --subscribers;
    }

    std::atomic<int> subscribers{0};
    /** The pictures sent so far. */
    std::atomic<int> sent{0};

private:
    void send()
    {
        int at = 0;
        while (!ended) {
            if (subscribers > 0) {
                emitPicture(at++);
            }
            std::this_thread::sleep_for(std::chrono::milliseconds(100));
        }
    }

    /** A grey picture of 320 by 240 with a bar that moves, so that each differs from the last. */
    void emitPicture(int at)
    {
        AVFrame* picture = av_frame_alloc();
        if (!picture) {
            return;
        }
        picture->width = 320;
        picture->height = 240;
        picture->format = AV_PIX_FMT_YUV420P;
        if (av_image_alloc(picture->data, picture->linesize, picture->width, picture->height,
                           AV_PIX_FMT_YUV420P, VideoFrame::dataAlignment)
            < 0) {
            av_frame_free(&picture);
            return;
        }
        for (int y = 0; y < picture->height; ++y) {
            uint8_t* const row = picture->data[0] + y * picture->linesize[0];
            for (int x = 0; x < picture->width; ++x) {
                row[x] = static_cast<uint8_t>((x / 16 + at) % 4 == 0 ? 220 : 90);
            }
        }
        for (int plane = 1; plane < 3; ++plane) {
            for (int y = 0; y < picture->height / 2; ++y) {
                std::fill_n(picture->data[plane] + y * picture->linesize[plane], picture->width / 2,
                            static_cast<uint8_t>(128));
            }
        }
        ++sent;
        emit frameAvailable(std::make_shared<VideoFrame>(id, picture, true));
    }

    std::atomic<bool> ended{false};
    std::thread sender;
};

/** What the CoreAV of a node told of its calls. */
struct Told
{
    int invited = 0;
    int started = 0;
    int ended = 0;
    int failed = 0;
};

/** A node with calls. */
struct Node
{
    // Apart from the node: what another thread told may come after the node went.
    const std::shared_ptr<Told> told = std::make_shared<Told>();
    MockBootstrapListGenerator nodes;
    MadeUpAudio audio;
    // KHANDAQ (CALL-04, 13.12.2026): the camera of its calls, before its CoreAV, which goes first.
    MadeUpCamera madeUpCamera;
    std::unique_ptr<CameraSource> camera;
    ToxCorePtr core;
    CoreAV::CoreAVPtr av;
    uint32_t other = 0;

    AvLoop* loop() const
    {
        return av->findChild<AvLoop*>(QString(), Qt::FindDirectChildrenOnly);
    }

    /** Whether the loop of toxav runs, asked on its thread after what was posted to it. */
    bool iterates() const
    {
        AvLoop* const own = loop();
        bool running = false;
        QMetaObject::invokeMethod(
            own, [own, &running]() { running = own->isRunning(); }, Qt::BlockingQueuedConnection);
        return running;
    }

    bool linked() const
    {
        const QMutexLocker locker{&core->getCoreLoopLock()};
        return tox_friend_get_connection_status(core->getTox(), other, nullptr)
               != TOX_CONNECTION_NONE;
    }
};
} // namespace

class TestCoreAvCalls : public QObject
{
    Q_OBJECT
public:
    explicit TestCoreAvCalls(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void init();
    void cleanupTestCase();

    void theNodesAreLinked();
    void theSoundOfACallGoesBothWays_data();
    void theSoundOfACallGoesBothWays();
    void aSecondCallRightAfterTheFirst();
    void aCallEndedAsItRings();
    void aCallNextToAGroupCall();
    void callAfterCallGoesOnItsThread();
    void ourCameraGoesOffAndOnInAVideoCall();
    void aStandInCameraIsTakenOnceAndPassesItsPictures();
    void aNodeGoesWithItsGroupCalls();
    void aNodeGoesWithItsCalls();

private:
    void make(Node& node);
    /** Whether the test that runs needs Alice and Bob. */
    bool needsTheLink() const;
    /** caller calls and callee answers: both hear each other. */
    void talk(Node& caller, Node& callee);
    /** One hangs up, and the loops of both rest. */
    void hangUp(Node& one, Node& theOther);

    const QString home;
    QuietMessages messages;
    MockSettings coreSettings;
    std::unique_ptr<Settings> settings;
    std::unique_ptr<Node> alice;
    std::unique_ptr<Node> bob;
};

void TestCoreAvCalls::make(Node& node)
{
    // In the order of Profile::initCore.
    node.core = Core::makeToxCore({}, coreSettings, node.nodes);
    QVERIFY(node.core);
    // KHANDAQ (CALL-04, 13.12.2026): a camera of made-up pictures; no device of this computer.
    node.camera.reset(new CameraSource(*settings));
    node.camera->setStandIn(&node.madeUpCamera);
    node.av = CoreAV::makeCoreAV(node.core->getTox(), node.core->getCoreLoopLock(), *settings,
                                 *settings, *settings, *node.camera);
    QVERIFY(node.av);
    node.av->setAudio(node.audio);
    const std::shared_ptr<Told> told = node.told;
    connect(node.av.get(), &CoreAV::avInvite, this, [told](uint32_t, bool) { ++told->invited; });
    connect(node.av.get(), &CoreAV::avStart, this, [told](uint32_t, bool) { ++told->started; });
    connect(node.av.get(), &CoreAV::avEnd, this, [told](uint32_t, bool error) {
        ++told->ended;
        told->failed += error ? 1 : 0;
    });
    node.core->setAv(node.av.get());
    node.av->start();
}

void TestCoreAvCalls::initTestCase()
{
    // Nexus does this for the app: CoreAV tells of a call from the thread of toxav.
    qRegisterMetaType<uint32_t>("uint32_t");
    // A Settings reads and writes the settings file of the Khandaq of this computer: it is made
    // only when that file lies in the home of the test.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        return;
    }
    settings.reset(new Settings(messages));
    alice.reset(new Node());
    bob.reset(new Node());
    make(*alice);
    make(*bob);
    if (QTest::currentTestFailed()) {
        return;
    }
    alice->nodes.setBootstrapNodes(MockBootstrapListGenerator::makeListFromSelf(*bob->core));
    bob->nodes.setBootstrapNodes(MockBootstrapListGenerator::makeListFromSelf(*alice->core));
    alice->core->start();
    bob->core->start();
    alice->core->acceptFriendRequest(bob->core->getSelfPublicKey());
    bob->core->acceptFriendRequest(alice->core->getSelfPublicKey());
    QCOMPARE(alice->core->getFriendList().size(), 1);
    QCOMPARE(bob->core->getFriendList().size(), 1);
    alice->other = alice->core->getFriendList().first();
    bob->other = bob->core->getFriendList().first();
    std::ignore =
        QTest::qWaitFor([this]() { return alice->linked() && bob->linked(); }, linkTimeoutMs);
}

void TestCoreAvCalls::theNodesAreLinked()
{
    // What follows needs it, and is skipped without it.
    QVERIFY(alice->linked() && bob->linked());
}

bool TestCoreAvCalls::needsTheLink() const
{
    const QByteArray test = QTest::currentTestFunction();
    return test != "aNodeGoesWithItsGroupCalls" && test != "theNodesAreLinked"
           && test != "aStandInCameraIsTakenOnceAndPassesItsPictures";
}

void TestCoreAvCalls::init()
{
    if (!settings) {
        QSKIP("No home of the test's own for the settings of calls");
    }
    if (!needsTheLink()) {
        return;
    }
    if (!alice->linked() || !bob->linked()) {
        QSKIP("The two nodes have no link");
    }
    // Nothing is left of the test before.
    QVERIFY(alice->loop() && bob->loop());
    QTRY_VERIFY_WITH_TIMEOUT(!alice->iterates() && !bob->iterates(), callTimeoutMs);
    *alice->told = Told();
    *bob->told = Told();
    std::ignore = alice->audio.takeReleases();
    std::ignore = bob->audio.takeReleases();
}

void TestCoreAvCalls::cleanupTestCase()
{
    // CoreAV goes before the Core it calls over, as in Profile.
    alice.reset();
    bob.reset();
    settings.reset();
}

void TestCoreAvCalls::talk(Node& caller, Node& callee)
{
    const int invited = callee.told->invited;
    const int started = caller.told->started;
    QVERIFY(caller.av->startCall(caller.other, false));
    // The loop runs from the ring on, before the first frame.
    QVERIFY(caller.iterates());
    QTRY_COMPARE_WITH_TIMEOUT(callee.told->invited, invited + 1, callTimeoutMs);
    QVERIFY(callee.iterates());
    QVERIFY(callee.av->answerCall(callee.other, false));
    QTRY_COMPARE_WITH_TIMEOUT(caller.told->started, started + 1, callTimeoutMs);
    const int atCaller = caller.audio.heard;
    const int atCallee = callee.audio.heard;
    QTRY_VERIFY_WITH_TIMEOUT(caller.audio.heard >= atCaller + soundFrames
                                 && callee.audio.heard >= atCallee + soundFrames,
                             callTimeoutMs);
}

void TestCoreAvCalls::hangUp(Node& one, Node& theOther)
{
    const int ended = theOther.told->ended;
    QVERIFY(one.av->cancelCall(one.other));
    QTRY_COMPARE_WITH_TIMEOUT(theOther.told->ended, ended + 1, callTimeoutMs);
    QTRY_VERIFY_WITH_TIMEOUT(!one.iterates() && !theOther.iterates(), callTimeoutMs);
    QCOMPARE(one.told->failed, 0);
    QCOMPARE(theOther.told->failed, 0);
    // KHANDAQ (calls, 04.12.2026): each call went on the thread of its CoreAV, which delivers what
    // its microphone posts to it. A call deleted on the thread that hung up, or on Core's when the
    // other side did, could go while that thread delivered a frame to it, and the loop crashed.
    for (Node* const node : {&one, &theOther}) {
        QTRY_COMPARE_WITH_TIMEOUT(node->audio.openSources(), 0, callTimeoutMs);
        const QList<QThread*> released = node->audio.takeReleases();
        QVERIFY(!released.isEmpty());
        for (QThread* const thread : released) {
            const QString name = thread == qApp->thread() ? QStringLiteral("main")
                                                            : thread->objectName();
            QVERIFY2(thread == node->av->thread(),
                     qPrintable(QStringLiteral("a call went on the thread \"%1\", not on CoreAV's")
                                    .arg(name)));
        }
    }
}

void TestCoreAvCalls::theSoundOfACallGoesBothWays_data()
{
    QTest::addColumn<bool>("aliceCalls");
    QTest::addColumn<bool>("callerHangsUp");
    QTest::newRow("alice calls and hangs up") << true << true;
    QTest::newRow("alice calls and bob hangs up") << true << false;
    QTest::newRow("bob calls and hangs up") << false << true;
    QTest::newRow("bob calls and alice hangs up") << false << false;
}

void TestCoreAvCalls::theSoundOfACallGoesBothWays()
{
    QFETCH(bool, aliceCalls);
    QFETCH(bool, callerHangsUp);
    Node& caller = aliceCalls ? *alice : *bob;
    Node& callee = aliceCalls ? *bob : *alice;
    talk(caller, callee);
    if (QTest::currentTestFailed()) {
        return;
    }
    // KHANDAQ (CALL-04, 13.12.2026): an audio call has no camera to turn off.
    QVERIFY(!caller.av->setCallCameraOff(caller.other, true));
    QVERIFY(!caller.av->isCallCameraOff(caller.other));
    QCOMPARE(caller.madeUpCamera.subscribers.load(), 0);
    if (callerHangsUp) {
        hangUp(caller, callee);
    } else {
        hangUp(callee, caller);
    }
}

void TestCoreAvCalls::aSecondCallRightAfterTheFirst()
{
    talk(*alice, *bob);
    if (QTest::currentTestFailed()) {
        return;
    }
    // Alice hangs up and calls again at once, while the end of the first is on its way to Bob.
    QVERIFY(alice->av->cancelCall(alice->other));
    talk(*alice, *bob);
    if (QTest::currentTestFailed()) {
        return;
    }
    QCOMPARE(bob->told->ended, 1);
    hangUp(*alice, *bob);
    if (QTest::currentTestFailed()) {
        return;
    }
    // And back at once, from the other side.
    talk(*bob, *alice);
    if (QTest::currentTestFailed()) {
        return;
    }
    hangUp(*alice, *bob);
}

void TestCoreAvCalls::aCallEndedAsItRings()
{
    // The caller gives up before an answer: both rest.
    QVERIFY(alice->av->startCall(alice->other, false));
    QTRY_COMPARE_WITH_TIMEOUT(bob->told->invited, 1, callTimeoutMs);
    QVERIFY(alice->iterates() && bob->iterates());
    hangUp(*alice, *bob);
    if (QTest::currentTestFailed()) {
        return;
    }
    // The other side declines.
    QVERIFY(alice->av->startCall(alice->other, false));
    QTRY_COMPARE_WITH_TIMEOUT(bob->told->invited, 2, callTimeoutMs);
    hangUp(*bob, *alice);
    if (QTest::currentTestFailed()) {
        return;
    }
    // Given up at once, before the ring went anywhere; then a call as any other.
    QVERIFY(alice->av->startCall(alice->other, false));
    QVERIFY(alice->av->cancelCall(alice->other));
    // The thread of CoreAV may have iterated between the two: it rests at its next tick then.
    QTRY_VERIFY_WITH_TIMEOUT(!alice->iterates(), callTimeoutMs);
    QTRY_VERIFY_WITH_TIMEOUT(bob->told->invited == 3 && bob->told->ended == 3 && !bob->iterates(),
                             callTimeoutMs);
    talk(*alice, *bob);
    if (QTest::currentTestFailed()) {
        return;
    }
    hangUp(*bob, *alice);
}

void TestCoreAvCalls::aCallNextToAGroupCall()
{
    // The sound of a group is decoded in tox_iterate (groupav.c) and sent from the audio thread: a
    // group call leaves the loop as it is, with a call and without one.
    MockGroupQuery query;
    query.setAsEmptyGroup();
    MockCoreIdHandler ids;
    FriendList friends;
    Group group(0, GroupId(), QStringLiteral("Voices"), true, QStringLiteral("Alice"), query, ids,
                friends);
    alice->av->joinGroupCall(group);
    QVERIFY(alice->av->isCallActive(&group));
    QVERIFY(!alice->iterates());
    talk(*bob, *alice);
    if (QTest::currentTestFailed()) {
        alice->av->leaveGroupCall(static_cast<int>(group.getId()));
        return;
    }
    QVERIFY(alice->av->isCallActive(&group));
    alice->av->leaveGroupCall(static_cast<int>(group.getId()));
    QVERIFY(alice->iterates());
    const int heard = alice->audio.heard;
    QTRY_VERIFY_WITH_TIMEOUT(alice->audio.heard >= heard + soundFrames, callTimeoutMs);
    hangUp(*alice, *bob);
}

void TestCoreAvCalls::callAfterCallGoesOnItsThread()
{
    // KHANDAQ (calls, 04.12.2026): calls one after another, each side calling and hanging up in
    // turn, as the hang-up that crashed the loop of CoreAV once in a busy run.
    for (int round = 0; round < 8; ++round) {
        Node& caller = round % 2 == 0 ? *alice : *bob;
        Node& callee = round % 2 == 0 ? *bob : *alice;
        talk(caller, callee);
        if (QTest::currentTestFailed()) {
            return;
        }
        if (round % 4 < 2) {
            hangUp(caller, callee);
        } else {
            hangUp(callee, caller);
        }
        if (QTest::currentTestFailed()) {
            return;
        }
    }
}

void TestCoreAvCalls::ourCameraGoesOffAndOnInAVideoCall()
{
    // KHANDAQ (CALL-04, 13.12.2026; docs/CALL-ON-TOP.md section 4): Alice turns her camera off in a
    // video call: her camera is let go, and Bob is told that her video stopped and gets none of it;
    // on again, her camera is taken again and Bob gets her video again.
    QVERIFY(!alice->av->setCallCameraOff(alice->other, true));
    QVERIFY(alice->av->startCall(alice->other, true));
    QTRY_COMPARE_WITH_TIMEOUT(bob->told->invited, 1, callTimeoutMs);
    QVERIFY(bob->av->answerCall(bob->other, true));
    QTRY_COMPARE_WITH_TIMEOUT(alice->told->started, 1, callTimeoutMs);
    QTRY_COMPARE_WITH_TIMEOUT(alice->madeUpCamera.subscribers.load(), 1, callTimeoutMs);
    QVERIFY(!alice->av->isCallCameraOff(alice->other));

    VideoSource* const hers = bob->av->getVideoSourceFromCall(static_cast<int>(bob->other));
    QVERIFY(hers != nullptr);
    std::atomic<int> pictures{0};
    std::atomic<int> stops{0};
    const QMetaObject::Connection gotPicture = connect(
        hers, &VideoSource::frameAvailable, [&pictures](std::shared_ptr<VideoFrame>) { ++pictures; });
    const QMetaObject::Connection gotStop =
        connect(hers, &VideoSource::sourceStopped, [&stops]() { ++stops; });
    hers->subscribe();
    const auto done = [&]() {
        hers->unsubscribe();
        disconnect(gotPicture);
        disconnect(gotStop);
    };
    QTRY_VERIFY_WITH_TIMEOUT(pictures >= 5, callTimeoutMs);
    QCOMPARE(stops.load(), 0);

    QVERIFY(alice->av->setCallCameraOff(alice->other, true));
    QVERIFY(alice->av->isCallCameraOff(alice->other));
    QCOMPARE(alice->madeUpCamera.subscribers.load(), 0);
    QTRY_COMPARE_WITH_TIMEOUT(stops.load(), 1, callTimeoutMs);
    // What was on its way before the stop came; then nothing for a second.
    QTest::qWait(300);
    const int stoppedAt = pictures;
    QTest::qWait(1000);
    QCOMPARE(pictures.load(), stoppedAt);
    // Off twice is off once.
    QVERIFY(alice->av->setCallCameraOff(alice->other, true));
    QCOMPARE(alice->madeUpCamera.subscribers.load(), 0);

    QVERIFY(alice->av->setCallCameraOff(alice->other, false));
    QVERIFY(!alice->av->isCallCameraOff(alice->other));
    QCOMPARE(alice->madeUpCamera.subscribers.load(), 1);
    QTRY_VERIFY_WITH_TIMEOUT(pictures >= stoppedAt + 5, callTimeoutMs);
    // Bob's camera went on all along: his call took it on the thread of his node's core.
    QTRY_COMPARE_WITH_TIMEOUT(bob->madeUpCamera.subscribers.load(), 1, callTimeoutMs);
    done();

    // A call that ends with the camera off lets it go once, not twice: the next one that takes the
    // camera opens it.
    QVERIFY(alice->av->setCallCameraOff(alice->other, true));
    hangUp(*alice, *bob);
    // A call goes on CoreAV's thread, and lets the camera go on the camera's (CameraSource::setStandIn).
    QTRY_COMPARE_WITH_TIMEOUT(alice->madeUpCamera.subscribers.load(), 0, callTimeoutMs);
    QTRY_COMPARE_WITH_TIMEOUT(bob->madeUpCamera.subscribers.load(), 0, callTimeoutMs);
    QTRY_COMPARE_WITH_TIMEOUT(alice->audio.openSources(), 0, callTimeoutMs);
    alice->camera->subscribe();
    QCOMPARE(alice->madeUpCamera.subscribers.load(), 1);
    alice->camera->unsubscribe();
    QCOMPARE(alice->madeUpCamera.subscribers.load(), 0);
}

void TestCoreAvCalls::aStandInCameraIsTakenOnceAndPassesItsPictures()
{
    // KHANDAQ (CALL-04, 13.12.2026): the camera of the app with a stand-in in place of its device: a
    // call and the box of our video subscribe both, the stand-in is subscribed once, and its pictures
    // come out as the camera's.
    CameraSource camera(*settings);
    MadeUpCamera made;
    QVERIFY(camera.isNone());
    camera.setStandIn(&made);
    QVERIFY(!camera.isNone());
    std::atomic<int> pictures{0};
    const QMetaObject::Connection counting = connect(
        &camera, &VideoSource::frameAvailable, [&pictures](std::shared_ptr<VideoFrame>) { ++pictures; });
    camera.subscribe();
    camera.subscribe();
    QCOMPARE(made.subscribers.load(), 1);
    QTRY_VERIFY_WITH_TIMEOUT(pictures >= 3, callTimeoutMs);
    camera.unsubscribe();
    QCOMPARE(made.subscribers.load(), 1);
    camera.unsubscribe();
    QCOMPARE(made.subscribers.load(), 0);
    disconnect(counting);
    camera.setStandIn(nullptr);
    QVERIFY(camera.isNone());
}

void TestCoreAvCalls::aNodeGoesWithItsGroupCalls()
{
    // Each takes itself out of the calls as the node ends it (AddressSanitizer).
    MockGroupQuery query;
    query.setAsEmptyGroup();
    MockCoreIdHandler ids;
    FriendList friends;
    std::vector<std::unique_ptr<Group>> groups;
    Node node;
    make(node);
    if (QTest::currentTestFailed()) {
        return;
    }
    for (int number = 0; number < 5; ++number) {
        groups.emplace_back(new Group(number, GroupId(), QStringLiteral("Voices"), true,
                                      QStringLiteral("Alice"), query, ids, friends));
        node.av->joinGroupCall(*groups.back());
        QVERIFY(node.av->isCallActive(groups.back().get()));
    }
    node.av.reset();
    // KHANDAQ (calls, 04.12.2026): left to the loop of CoreAV's thread (ToxCallDeleter), the calls
    // went with that thread, before the node's audio.
    QCOMPARE(node.audio.openSources(), 0);
}

void TestCoreAvCalls::aNodeGoesWithItsCalls()
{
    // Last: Alice goes in the middle of a call, with group calls next to it.
    MockGroupQuery query;
    query.setAsEmptyGroup();
    MockCoreIdHandler ids;
    FriendList friends;
    const QString self = QStringLiteral("Alice");
    Group one(1, GroupId(), QStringLiteral("One"), true, self, query, ids, friends);
    Group two(2, GroupId(), QStringLiteral("Two"), true, self, query, ids, friends);
    alice->av->joinGroupCall(one);
    alice->av->joinGroupCall(two);
    talk(*alice, *bob);
    const bool talked = !QTest::currentTestFailed();
    const std::shared_ptr<Told> told = alice->told;
    // KHANDAQ (calls, 04.12.2026): CoreAV first, as the node lets it go: its calls went with the
    // thread of CoreAV (ToxCallDeleter), before the node's audio.
    alice->av.reset();
    const int open = alice->audio.openSources();
    alice.reset();
    QCOMPARE(open, 0);
    if (!talked) {
        return;
    }
    QCOMPARE(told->ended, 1);
    // Bob hears of it, or calls her offline later.
    QTRY_COMPARE_WITH_TIMEOUT(bob->told->ended, 1, linkTimeoutMs);
    QTRY_VERIFY_WITH_TIMEOUT(!bob->iterates(), callTimeoutMs);
}

int main(int argc, char* argv[])
{
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // Calls need a Settings, which reads and writes the settings of the home folder: the test gets
    // a home of its own, which goes with it.
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    TestCoreAvCalls test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "coreavcalls_test.moc"
