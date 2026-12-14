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

#include "audio/iaudiocontrol.h"
#include "audio/iaudiosink.h"
#include "audio/iaudiosource.h"
#include "src/chatlog/content/aircircletile.h"
#include "src/chatlog/content/filetransferwidget.h"
#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/aircircleencoder.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airvideoframe.h"
#include "src/model/air/airvideomessage.h"
#include "src/model/group.h"
#include "src/model/notes.h"
#include "src/model/sessionchatlog.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/platform/mediaaccess.h"
#include "src/video/videoframe.h"
#include "src/video/videosource.h"
#include "src/widget/air/aircircleplayer.h"
#include "src/widget/air/aircirclerecorder.h"
#include "src/widget/air/aircirclerecording.h"
#include "src/widget/air/aircomposer.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airvoicerecorder.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/form/groupchatform.h"
#include "src/widget/form/notesform.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"
#include "src/widget/translator.h"

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoresettings.h"
#include "test/widget/openfiles.h"

#include <QAbstractButton>
#include <QApplication>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QLabel>
#include <QMenu>
#include <QMouseEvent>
#include <QPainter>
#include <QSignalSpy>
#include <QStandardPaths>
#include <QTextEdit>
#include <QTemporaryDir>
#include <QTimer>
#include <QtTest/QtTest>

#include <tox/tox.h>

#include <cmath>
#include <cstring>
#include <limits>
#include <memory>
#include <tuple>

extern "C"
{
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wold-style-cast"
#include <libavutil/imgutils.h>
#pragma GCC diagnostic pop
}

/*
 * KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 1, desktop): recording with the button of the
 * field. Its gesture (a click switches, a hold records, up locks, to the start edge cancels, let go
 * sends; a key records hands-free), the row while a recording shows, the circle over the
 * conversation, and the whole way in a group's form, from a camera and a microphone the test makes
 * (test cards and a tone; never the computer's), to the file and its tag. With
 * KHANDAQ_CIRCLE_REC_SHOTS naming a folder, the shots of the recording, en and ar, light and dark.
 */

using Words = AirStrings::Text;

namespace {
using namespace Air::VideoMessage;

constexpr int rate = 48000;
constexpr size_t chunk = rate / 50;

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

/** A microphone of the test: a 440 Hz tone, as much of it as it is asked for. */
class ToneMicrophone : public IAudioSource
{
public:
    operator bool() const override
    {
        return true;
    }
    void say(qint64 ms)
    {
        const size_t total = static_cast<size_t>(ms * rate / 1000);
        std::vector<int16_t> piece(chunk);
        for (size_t done = 0; done < total; done += chunk) {
            const size_t count = std::min(chunk, total - done);
            for (size_t i = 0; i < count; ++i) {
                piece[i] = static_cast<int16_t>(
                    12000.0 * std::sin(2.0 * 3.14159265358979 * 440.0 * (said + i) / rate));
            }
            said += count;
            emit frameAvailable(piece.data(), count, 1, rate);
        }
    }
    size_t said = 0;
};

/** The audio of the test: its microphones are tones; it plays nothing. */
class ToneAudio : public IAudioControl
{
public:
    ~ToneAudio() override;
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
        return false;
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
        return std::unique_ptr<IAudioSink>();
    }
    std::unique_ptr<IAudioSink> makeCallSink() override
    {
        return std::unique_ptr<IAudioSink>();
    }
    std::unique_ptr<IAudioSource> makeSource() override
    {
        auto* const made = new ToneMicrophone;
        latest = made;
        return std::unique_ptr<IAudioSource>(made);
    }
    QPointer<ToneMicrophone> latest;
};

ToneAudio::~ToneAudio() = default;

/** A test card: the left half blue, the right half sand, a white ring in the middle. */
QImage card(const QSize& size)
{
    QImage image(size, QImage::Format_RGB888);
    image.fill(QColor(0xf6, 0xc8, 0x5f));
    QPainter painter(&image);
    painter.fillRect(0, 0, size.width() / 2, size.height(), QColor(0x2e, 0x86, 0xab));
    painter.setRenderHint(QPainter::Antialiasing);
    painter.setPen(QPen(Qt::white, size.height() / 40.0));
    const qreal side = std::min(size.width(), size.height()) * 0.5;
    painter.drawEllipse(QRectF((size.width() - side) / 2, (size.height() - side) / 2, side, side));
    return image;
}

/** A camera of the test: it sends the cards it is given and counts who listens. */
class CardCamera : public VideoSource
{
public:
    void subscribe() override
    {
        ++subscribers;
    }
    void unsubscribe() override
    {
        --subscribers;
    }
    void push(const QImage& picture)
    {
        const QImage rgb = picture.convertToFormat(QImage::Format_RGB888);
        AVFrame* frame = av_frame_alloc();
        frame->width = rgb.width();
        frame->height = rgb.height();
        frame->format = AV_PIX_FMT_RGB24;
        if (av_image_alloc(frame->data, frame->linesize, rgb.width(), rgb.height(),
                           AV_PIX_FMT_RGB24, VideoFrame::dataAlignment)
            < 0) {
            av_frame_free(&frame);
            return;
        }
        for (int y = 0; y < rgb.height(); ++y) {
            std::memcpy(frame->data[0] + y * frame->linesize[0], rgb.constScanLine(y),
                        static_cast<size_t>(rgb.width()) * 3);
        }
        emit frameAvailable(std::make_shared<VideoFrame>(id, frame, true));
    }
    int subscribers = 0;
};

/** A group's form that keeps what it would send of a circle. */
class CircleForm : public GroupChatForm
{
public:
    using GroupChatForm::GroupChatForm;
    void sendCircle(const QString& path, const QByteArray& tag) override
    {
        sent.append(qMakePair(path, tag));
        if (passOn) {
            GroupChatForm::sendCircle(path, tag);
        }
    }
    /** KHANDAQ (MED-19, 14.12.2026): a voice note's file, kept as the group would take it. */
    void sendPreparedFiles(const QStringList& paths) override
    {
        voiceSent.append(paths);
    }
    /** The group of the test has nobody online: whether a send goes now is the test's. */
    bool canSendNow() const override
    {
        return sendable;
    }
    /** KHANDAQ (MED-19, 14.12.2026): nine members and nobody else online, once the test says so. */
    Air::GroupHint groupHint() const override
    {
        return nobodyOnline ? Air::GroupHint::make(Air::GroupReach::make(9, 9, 0, true))
                            : GroupChatForm::groupHint();
    }
    QVector<QPair<QString, QByteArray>> sent;
    QStringList voiceSent;
    bool passOn = false;
    bool sendable = true;
    bool nobodyOnline = false;
};

#ifndef KHANDAQ_VIDEO_MESSAGE_VECTORS
#error "KHANDAQ_VIDEO_MESSAGE_VECTORS names tools/video-messages/video_message_vectors.json (cmake/Testing.cmake)"
#endif

/** The cases of a section of the vectors every client reads. */
QJsonArray vectorCases(const QString& name)
{
    QFile file(QStringLiteral(KHANDAQ_VIDEO_MESSAGE_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonArray();
    }
    return QJsonDocument::fromJson(file.readAll()).object().value(name).toArray();
}

/** The colours the vectors name the corners by. */
QColor namedColour(const QString& name)
{
    if (name == QLatin1String("red")) {
        return QColor(0xd0, 0x20, 0x20);
    }
    if (name == QLatin1String("green")) {
        return QColor(0x20, 0xa0, 0x40);
    }
    if (name == QLatin1String("blue")) {
        return QColor(0x20, 0x40, 0xc0);
    }
    return QColor(0xf0, 0xf0, 0xf0);
}

/** The name of the colour of the vectors nearest to colour. */
QString nameOf(const QColor& colour)
{
    QString best;
    int least = std::numeric_limits<int>::max();
    for (const QString& name : {QStringLiteral("red"), QStringLiteral("green"), QStringLiteral("blue"),
                                QStringLiteral("white")}) {
        const QColor known = namedColour(name);
        const int distance = std::abs(known.red() - colour.red()) + std::abs(known.green() - colour.green())
                             + std::abs(known.blue() - colour.blue());
        if (distance < least) {
            least = distance;
            best = name;
        }
    }
    return best;
}

const QStringList cornerNames{QStringLiteral("top_left"), QStringLiteral("top_right"),
                              QStringLiteral("bottom_left"), QStringLiteral("bottom_right")};

/**
 * A picture of size as a camera gives it: the centre square in four quarters of the colours of
 * corners (by the names of the vectors), the bands a square cut leaves out black.
 */
QImage quarters(const QSize& size, const QJsonObject& corners)
{
    QImage image(size, QImage::Format_RGB888);
    image.fill(Qt::black);
    const int side = std::min(size.width(), size.height());
    const int left = (size.width() - side) / 2;
    const int top = (size.height() - side) / 2;
    const int half = side / 2;
    QPainter painter(&image);
    painter.fillRect(left, top, half, half, namedColour(corners.value(cornerNames[0]).toString()));
    painter.fillRect(left + half, top, side - half, half, namedColour(corners.value(cornerNames[1]).toString()));
    painter.fillRect(left, top + half, half, side - half, namedColour(corners.value(cornerNames[2]).toString()));
    painter.fillRect(left + half, top + half, side - half, side - half,
                     namedColour(corners.value(cornerNames[3]).toString()));
    return image;
}

/** The colours of the four quarters of square within image, read at their middles, by name. */
QJsonObject cornersOf(const QImage& image, const QRectF& square)
{
    QJsonObject read;
    const qreal quarter = square.width() / 4;
    const QPointF at[4] = {square.topLeft() + QPointF(quarter, quarter),
                           square.topLeft() + QPointF(3 * quarter, quarter),
                           square.topLeft() + QPointF(quarter, 3 * quarter),
                           square.topLeft() + QPointF(3 * quarter, 3 * quarter)};
    for (int i = 0; i < 4; ++i) {
        read.insert(cornerNames[i], nameOf(image.pixelColor(at[i].toPoint())));
    }
    return read;
}

/** The words of the toast over the window of widget; empty for none. */
QString toastOver(QWidget* widget)
{
    for (const AirToast* const toast : widget->window()->findChildren<AirToast*>()) {
        if (toast->isVisible()) {
            return toast->text();
        }
    }
    return QString();
}

AirDialog* dialogOver(QWidget* widget)
{
    for (AirDialog* const dialog : widget->window()->findChildren<AirDialog*>()) {
        if (dialog->isVisible()) {
            return dialog;
        }
    }
    return nullptr;
}

bool says(QWidget* dialog, const QString& words)
{
    for (const QLabel* const label : dialog->findChildren<QLabel*>()) {
        if (label->isVisible() && label->text().contains(words)) {
            return true;
        }
    }
    return false;
}

void mouse(QWidget* button, QEvent::Type type, const QPoint& at)
{
    const Qt::MouseButton which = type == QEvent::MouseMove ? Qt::NoButton : Qt::LeftButton;
    QMouseEvent event(type, at, button->mapToGlobal(at), which,
                      type == QEvent::MouseButtonRelease ? Qt::NoButton : Qt::LeftButton,
                      Qt::NoModifier);
    QApplication::sendEvent(button, &event);
}

/** The press lasts past the time of a tap: a hold. */
void holdDown(QWidget* button)
{
    mouse(button, QEvent::MouseButtonPress, button->rect().center());
    QTest::qWait(AirRecordGesture::tapMs + 80);
}

void moveBy(QWidget* button, const QPoint& by)
{
    mouse(button, QEvent::MouseMove, button->rect().center() + by);
}

void letGo(QWidget* button)
{
    mouse(button, QEvent::MouseButtonRelease, button->rect().center());
}

void click(QWidget* button)
{
    mouse(button, QEvent::MouseButtonPress, button->rect().center());
    mouse(button, QEvent::MouseButtonRelease, button->rect().center());
}

/**
 * KHANDAQ (13.12.2026): a circle the test sent goes from the folder, the player letting go of it
 * first: its preview may still be read, and Windows removes no file that is open. Sent, it stays
 * in the app; the test removes it so that the next case finds the folder empty.
 */
void removeSent(const QString& path)
{
    AirCirclePlayer::instance().release(path);
    QVERIFY(QFile::remove(path));
}

/**
 * KHANDAQ (13.12.2026): while this process holds the file at path open, its folder refuses to
 * have anything removed: what Windows does for the file itself (there nothing is changed). A
 * removal tried once while a read still holds the file fails, as it would on Windows; the
 * folder takes removals again once nothing holds it, or as this goes. As root (a container) a
 * folder refuses nothing, and the case shows only that the file goes.
 */
class RemovalRefusedWhileOpen : public QObject
{
public:
    explicit RemovalRefusedWhileOpen(const QString& path_)
        : path{path_}
        , folder{QFileInfo(path_).absolutePath()}
        , kept{QFile::permissions(folder)}
    {
        connect(&poll, &QTimer::timeout, this, &RemovalRefusedWhileOpen::follow);
        poll.start(5);
        follow();
    }
    ~RemovalRefusedWhileOpen() override
    {
        refuse(false);
    }

private:
    void follow()
    {
        refuse(openHere(path));
    }
    void refuse(bool refused)
    {
#ifndef Q_OS_WIN
        if (refused != refusing) {
            refusing = refused;
            const QFile::Permissions writes =
                QFile::WriteOwner | QFile::WriteUser | QFile::WriteGroup | QFile::WriteOther;
            QFile::setPermissions(folder, refused ? kept & ~writes : kept);
        }
#else
        std::ignore = refused;
#endif
    }

    const QString path;
    const QString folder;
    const QFile::Permissions kept;
    bool refusing = false;
    QTimer poll;
};

/** KHANDAQ (13.12.2026): every read of a circle lingers ms once open, as long as this lives. */
struct ReadsLinger
{
    explicit ReadsLinger(int ms)
    {
        AirCirclePlayer::setReadLingerForTest(ms);
    }
    ~ReadsLinger()
    {
        AirCirclePlayer::setReadLingerForTest(0);
    }
};
} // namespace

class TestCircleRecording : public QObject
{
    Q_OBJECT
public:
    explicit TestCircleRecording(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void init();
    void cleanup();
    void cleanupTestCase();

    void theGestureOfTheButton();
    void theComposerAsksAsTheGestureSays();
    void theRowWhileARecordingShows();
    void theCircleOverTheConversation();
    void aClickSwitchesAndIsKeptAndSaidOnce();
    void aHeldCircleGoesWhenLetGoWithItsTag();
    void aCircleIntoAGroupWhereNobodyIsGoesIntoItsQueue();
    void aVoiceNoteIntoAGroupWhereNobodyIsGoesIntoItsQueue();
    void whileWhatGoesIntoTheQueueShowsTheLineSaysItWaits();
    void underASecondNothingGoes();
    void aLockedCircleIsStoppedShownAndSent();
    void deleteAndSlideToCancelSendNothing();
    void aPreviewDeletedWhileItsReadLingersGoesAfterIt();
    void aKeyRecordsHandsFree();
    void aCameraThatGivesNoPictureSaysSoAndSendsNothing();
    void accessIsAskedAndTheNextHoldRecords();
    void aHeldVoiceNoteToo();
    void aVoiceNotePausesACircleThatPlaysWithSound();
    void theGroupTakesTheCircleUnderItsTag();
    void savedMessagesKeepACircleUnderItsTag();
    void theFileStandsAsTheCameraGivesItAndOnlyTheLiveCircleIsMirrored();
    void recordingShots();

private:
    /** The form starts a circle with a hold; the camera gives its first picture. */
    void holdACircle();
    QAbstractButton* button() const;
    AirComposer* composer() const;
    AirCircleRecording* overlay() const;
    /** Says ms of the tone into the recording's microphone. */
    void say(qint64 ms);

    const QString home;
    QuietMessages messages;
    std::unique_ptr<Settings> settings;
    Style style;
    std::unique_ptr<SmileyPack> smileys;
    std::unique_ptr<DocumentCache> documents;
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    ToxCorePtr core;
    FriendList friendList;
    GroupList groupList;
    int groupNumber = -1;
    std::unique_ptr<Group> group;
    std::unique_ptr<NotesDispatcher> dispatcher;
    std::unique_ptr<SessionChatLog> log;
    std::unique_ptr<CircleForm> form;
    ToneAudio audio;
    CardCamera camera;
    int switches = 0;
    QHash<int, MediaAccess::State> access;
    int asked = 0;
};

void TestCircleRecording::initTestCase()
{
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        QSKIP("The settings would not stay in the test's home");
    }
    if (!AirCircleEncoder::canEncode()) {
        QSKIP("This build cannot write circles");
    }
    // Never the system's question: the test's system answers.
    MediaAccess::setSystemForTests(
        [this](MediaAccess::Device device) {
            return access.value(static_cast<int>(device), MediaAccess::State::Granted);
        },
        [this](MediaAccess::Device device) {
            ++asked;
            access.insert(static_cast<int>(device), MediaAccess::State::Granted);
            return true;
        });
    settings.reset(new Settings(messages));
    smileys.reset(new SmileyPack(*settings));
    documents.reset(new DocumentCache(*smileys, *settings));
    AirStyle::instance().follow(*settings, style, nullptr);
    core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core for the group");
    }
    groupNumber = core->createGroup(QStringLiteral("Course"), TOX_GROUP_PRIVACY_STATE_PRIVATE);
    QVERIFY(groupNumber >= 0);
    AirVoiceRecorder::instance().setAudio(&audio);
    AirCircleRecorder::instance().setAudio(&audio);
    AirCircleRecorder::Camera devices;
    devices.source = &camera;
    devices.canSwitch = [] { return true; };
    devices.switchCamera = [this] { ++switches; };
    AirCircleRecorder::instance().setCamera(devices);
}

void TestCircleRecording::init()
{
    if (!core) {
        QSKIP("No core for the group");
    }
    access.clear();
    asked = 0;
    switches = 0;
    settings->setRecordsCircles(true);
    settings->setRecordSwitchSaid(true);
    group.reset(new Group(groupNumber,
                          core->getGroupPersistentId(static_cast<uint32_t>(groupNumber)),
                          QStringLiteral("Course"), false, QStringLiteral("Me"), *core, *core,
                          friendList));
    dispatcher.reset(new NotesDispatcher(nullptr));
    log.reset(new SessionChatLog(*core, friendList, groupList));
    form.reset(new CircleForm(*core, group.get(), *log, *dispatcher, *settings, *documents,
                              *smileys, style, messages, friendList, groupList));
    form->resize(720, 640);
    form->setVisible(true);
    QVERIFY(QTest::qWaitForWindowExposed(form.get()));
}

void TestCircleRecording::cleanup()
{
    AirCircleRecorder::instance().cancel();
    AirVoiceRecorder::instance().cancel();
    AirCirclePlayer::instance().stopAll();
    form.reset();
    log.reset();
    dispatcher.reset();
    group.reset();
    QCOMPARE(camera.subscribers, 0);
}

void TestCircleRecording::cleanupTestCase()
{
    AirCircleRecorder::instance().setCamera(AirCircleRecorder::Camera());
    AirCircleRecorder::instance().setAudio(nullptr);
    AirVoiceRecorder::instance().setAudio(nullptr);
    MediaAccess::setSystemForTests(nullptr, nullptr);
    core.reset();
    documents.reset();
    smileys.reset();
    settings.reset();
}

QAbstractButton* TestCircleRecording::button() const
{
    return form->findChild<QAbstractButton*>(QStringLiteral("composerVoice"));
}

AirComposer* TestCircleRecording::composer() const
{
    return form->findChild<AirComposer*>(QStringLiteral("airComposer"));
}

AirCircleRecording* TestCircleRecording::overlay() const
{
    return form->findChild<AirCircleRecording*>(QStringLiteral("circleRecording"));
}

void TestCircleRecording::say(qint64 ms)
{
    QVERIFY(audio.latest);
    audio.latest->say(ms);
}

void TestCircleRecording::holdACircle()
{
    QAbstractButton* const voice = button();
    QVERIFY(voice && voice->isVisible());
    QCOMPARE(composer()->recordKind(), AirComposer::RecordKind::Circle);
    holdDown(voice);
    QVERIFY(AirCircleRecorder::instance().isRecordingFor(form.get()));
    QCOMPARE(camera.subscribers, 1);
    QCOMPARE(composer()->recordingStage(), AirComposer::RecordingStage::Held);
    QVERIFY(overlay() && overlay()->isVisible());
    camera.push(card(QSize(640, 480)));
}

void TestCircleRecording::theGestureOfTheButton()
{
    using Step = AirRecordGesture::Step;
    AirRecordGesture gesture;
    // A tap: let go before 250 ms without moving.
    gesture.press(QPoint(10, 10));
    QCOMPARE(gesture.move(QPoint(13, 12), false), Step::None);
    QCOMPARE(gesture.release(), Step::Switch);
    // Held 250 ms: it records; let go: it is sent.
    gesture.press(QPoint(10, 10));
    QCOMPARE(gesture.held(), Step::Hold);
    QVERIFY(gesture.isHeld());
    QCOMPARE(gesture.move(QPoint(10, 10 - AirRecordGesture::lockDistance + 1), false), Step::None);
    QCOMPARE(gesture.release(), Step::Release);
    QCOMPARE(gesture.held(), Step::None);
    // Moved before the time of a tap: no tap, a hold.
    gesture.press(QPoint(10, 10));
    QCOMPARE(gesture.move(QPoint(10 + AirRecordGesture::slop, 10), false), Step::Hold);
    // Up: locked; then nothing more until the next press.
    QCOMPARE(gesture.move(QPoint(10, 10 - AirRecordGesture::lockDistance), false), Step::Lock);
    QCOMPARE(gesture.move(QPoint(-200, 10), false), Step::None);
    QCOMPARE(gesture.release(), Step::None);
    // Towards the start edge: the left in a left-to-right interface.
    gesture.press(QPoint(200, 10));
    QCOMPARE(gesture.held(), Step::Hold);
    QCOMPARE(gesture.move(QPoint(200 + AirRecordGesture::cancelDistance, 10), false), Step::None);
    QCOMPARE(gesture.move(QPoint(200 - AirRecordGesture::cancelDistance + 1, 10), false),
             Step::None);
    QCOMPARE(gesture.move(QPoint(200 - AirRecordGesture::cancelDistance, 10), false), Step::Cancel);
    QCOMPARE(gesture.release(), Step::None);
    // The right in Arabic.
    gesture.press(QPoint(200, 10));
    QCOMPARE(gesture.held(), Step::Hold);
    QCOMPARE(gesture.move(QPoint(200 - AirRecordGesture::cancelDistance, 10), true), Step::None);
    QCOMPARE(gesture.move(QPoint(200 + AirRecordGesture::cancelDistance, 10), true), Step::Cancel);
    // A press forgotten (the button went) asks for nothing when let go.
    gesture.press(QPoint(1, 1));
    gesture.reset();
    QCOMPARE(gesture.release(), Step::None);
}

void TestCircleRecording::theComposerAsksAsTheGestureSays()
{
    QWidget host;
    host.resize(700, 300);
    auto* const field = new QTextEdit();
    auto* const bar = new AirComposer(field, &host);
    bar->setGeometry(0, 100, 700, 200);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    auto* const voice = bar->findChild<QAbstractButton*>(QStringLiteral("composerVoice"));
    QVERIFY(voice);
    QSignalSpy switched(bar, &AirComposer::recordSwitchRequested);
    QSignalSpy handsFree(bar, &AirComposer::voiceRequested);
    QSignalSpy holds(bar, &AirComposer::recordHoldStarted);
    QSignalSpy locks(bar, &AirComposer::recordHoldLocked);
    QSignalSpy releases(bar, &AirComposer::recordHoldReleased);
    QSignalSpy cancels(bar, &AirComposer::voiceCancelRequested);

    // Where no circle goes (Saved Messages), a click records a voice note hands-free, as before.
    click(voice);
    QCOMPARE(handsFree.count(), 1);
    QCOMPARE(switched.count(), 0);
    // Where circles go, a click of the mouse switches; it no longer starts a voice note.
    bar->setCircleOffered(true);
    click(voice);
    QCOMPARE(switched.count(), 1);
    QCOMPARE(handsFree.count(), 1);
    QCOMPARE(holds.count(), 0);
    bar->setCircleOffered(false);
    // A hold starts; up locks; let go then asks nothing more.
    holdDown(voice);
    QCOMPARE(holds.count(), 1);
    bar->setRecordingStage(AirComposer::RecordingStage::Held);
    QVERIFY(voice->isVisible());
    moveBy(voice, QPoint(0, -AirRecordGesture::lockDistance - 4));
    QCOMPARE(locks.count(), 1);
    letGo(voice);
    QCOMPARE(releases.count(), 0);
    bar->setRecordingStage(AirComposer::RecordingStage::None);
    // A hold let go: sent.
    holdDown(voice);
    QCOMPARE(holds.count(), 2);
    bar->setRecordingStage(AirComposer::RecordingStage::Held);
    letGo(voice);
    QCOMPARE(releases.count(), 1);
    bar->setRecordingStage(AirComposer::RecordingStage::None);
    // A hold slid to the start edge: cancelled.
    holdDown(voice);
    bar->setRecordingStage(AirComposer::RecordingStage::Held);
    moveBy(voice, QPoint(-AirRecordGesture::cancelDistance - 4, 0));
    QCOMPARE(cancels.count(), 1);
    letGo(voice);
    QCOMPARE(releases.count(), 1);
    bar->setRecordingStage(AirComposer::RecordingStage::None);
    // A key, a screen reader (click()) record hands-free at once.
    voice->setFocus();
    QTest::keyClick(voice, Qt::Key_Space);
    QCOMPARE(handsFree.count(), 2);
    QTest::keyClick(voice, Qt::Key_Return);
    QCOMPARE(handsFree.count(), 3);
    voice->click();
    QCOMPARE(handsFree.count(), 4);
    QCOMPARE(switched.count(), 1);

    // Where circles go: the tooltip says what a click and a hold do, the menu offers the switch.
    QVERIFY(!voice->toolTip().contains(AirStrings::text(Words::RecordButtonHint)));
    bar->setCircleOffered(true);
    QCOMPARE(voice->accessibleName(), AirStrings::text(Words::ComposeVoice));
    QVERIFY(voice->toolTip().contains(AirStrings::text(Words::RecordButtonHint)));
    QCOMPARE(voice->accessibleDescription(), AirStrings::text(Words::RecordSwitchToVideo));
    QContextMenuEvent menuAsk(QContextMenuEvent::Mouse, voice->rect().center(),
                              voice->mapToGlobal(voice->rect().center()));
    QApplication::sendEvent(voice, &menuAsk);
    auto* const menu = voice->findChild<QMenu*>(QStringLiteral("composerRecordMenu"));
    QVERIFY(menu);
    QCOMPARE(menu->actions().size(), 1);
    QCOMPARE(menu->actions().first()->text(), AirStrings::text(Words::RecordSwitchToVideo));
    menu->actions().first()->trigger();
    QCOMPARE(switched.count(), 2);
    menu->close();
    bar->setRecordKind(AirComposer::RecordKind::Circle, true);
    QCOMPARE(voice->accessibleName(), AirStrings::text(Words::RecordVideo));
    QCOMPARE(voice->accessibleDescription(), AirStrings::text(Words::RecordSwitchToVoice));
    // The switch lights the button up a moment.
    QVERIFY(voice->isChecked());
    QTRY_VERIFY(!voice->isChecked());
    // Not offered (Saved Messages, a build that cannot write circles): back to the microphone.
    bar->setCircleOffered(false);
    QCOMPARE(bar->recordKind(), AirComposer::RecordKind::Voice);
    bar->setRecordKind(AirComposer::RecordKind::Circle);
    QCOMPARE(bar->recordKind(), AirComposer::RecordKind::Voice);
}

void TestCircleRecording::theRowWhileARecordingShows()
{
    QWidget host;
    host.resize(700, 300);
    auto* const field = new QTextEdit();
    auto* const bar = new AirComposer(field, &host);
    bar->setGeometry(0, 100, 700, 200);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    const auto part = [bar](const char* name) {
        return bar->findChild<QWidget*>(QLatin1String(name));
    };
    auto* const voice = qobject_cast<QAbstractButton*>(part("composerVoice"));
    auto* const cancel = qobject_cast<QAbstractButton*>(part("composerVoiceCancel"));
    auto* const pause = part("composerVoicePause");
    auto* const stop = qobject_cast<QAbstractButton*>(part("composerCircleStop"));
    auto* const send = part("composerSend");
    auto* const recording = part("composerRecording");
    auto* const progress = part("composerRecordingBar");
    bar->setCircleOffered(true);

    // A voice note held: the bar says "Slide to cancel", the button stays under the pointer.
    bar->setRecordingStage(AirComposer::RecordingStage::Held);
    QVERIFY(recording->isVisible());
    QVERIFY(voice->isVisible());
    QVERIFY(!cancel->isVisible());
    QVERIFY(!send->isVisible());
    QVERIFY(!field->isVisible());
    QVERIFY(recording->accessibleName().startsWith(AirStrings::text(Words::RecordSlideToCancel)));
    auto* const lockHint = host.findChild<QWidget*>(QStringLiteral("composerLockHint"));
    QVERIFY(lockHint && lockHint->isVisible());
    QVERIFY(lockHint->geometry().bottom() < voice->mapTo(&host, QPoint()).y());
    // Locked, as before: the cross, the pause and Send.
    bar->setRecordingStage(AirComposer::RecordingStage::Locked);
    QVERIFY(!voice->isVisible());
    QVERIFY(cancel->isVisible());
    QCOMPARE(cancel->accessibleName(), AirStrings::text(Words::ComposeVoiceCancel));
    QVERIFY(pause->isVisible());
    QVERIFY(!stop->isVisible());
    QVERIFY(send->isVisible());
    QVERIFY(!lockHint->isVisible());
    QVERIFY(recording->accessibleName().startsWith(AirStrings::text(Words::ComposeRecording)));
    bar->setRecordingStage(AirComposer::RecordingStage::None);

    // A circle locked: the trash (Cancel), its time and the red dot, Stop; no Send, no pause.
    bar->setRecordKind(AirComposer::RecordKind::Circle);
    bar->setRecordingStage(AirComposer::RecordingStage::Locked);
    QVERIFY(cancel->isVisible());
    QCOMPARE(cancel->accessibleName(), AirStrings::text(Words::CircleCancel));
    QVERIFY(stop->isVisible());
    QCOMPARE(stop->accessibleName(), AirStrings::text(Words::CircleStop));
    QVERIFY(stop->hasFocus());
    QVERIFY(!pause->isVisible());
    QVERIFY(!send->isVisible());
    QVERIFY(progress->isVisible());
    QVERIFY(recording->accessibleName().startsWith(AirStrings::text(Words::VideoMessage)));
    QSignalSpy stops(bar, &AirComposer::circleStopRequested);
    stop->click();
    QCOMPARE(stops.count(), 1);
    QTest::keyClick(stop, Qt::Key_Return);
    QCOMPARE(stops.count(), 2);
    // Its preview: the trash (Delete) and Send.
    bar->setRecordingStage(AirComposer::RecordingStage::Preview);
    QCOMPARE(cancel->accessibleName(), AirStrings::text(Words::CircleDelete));
    QVERIFY(!stop->isVisible());
    QVERIFY(send->isVisible());
    QVERIFY(!progress->isVisible());
    QSignalSpy sends(bar, &AirComposer::voiceSendRequested);
    QTest::keyClick(send, Qt::Key_Return);
    QCOMPARE(sends.count(), 1);
    bar->setRecordingStage(AirComposer::RecordingStage::None);
    QVERIFY(field->isVisible());
    QVERIFY(voice->isVisible());
}

void TestCircleRecording::theCircleOverTheConversation()
{
    QWidget host;
    host.resize(800, 700);
    auto* const covered = new QWidget(&host);
    covered->setGeometry(0, 0, 800, 560);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    AirCircleRecording recording(covered);
    recording.show();
    QCOMPARE(recording.geometry(), covered->geometry());
    // At most 320 across; smaller where it does not fit.
    QCOMPARE(recording.circleRect().width(), 320.0);
    covered->setGeometry(0, 0, 300, 260);
    QCOMPARE(recording.geometry(), covered->geometry());
    QVERIFY(recording.circleRect().width() < 260);
    covered->setGeometry(0, 0, 800, 560);
    QCOMPARE(recording.stage(), AirCircleRecording::Stage::Waiting);
    // The camera mirrored as a mirror is; the ring of the minute.
    recording.setPicture(card(QSize(480, 480)));
    QCOMPARE(recording.stage(), AirCircleRecording::Stage::Recording);
    QVERIFY(recording.drawsMirrored());
    recording.setProgress(0.25);
    QCOMPARE(recording.ringShare(), 0.25);
    const QImage drawn = recording.grab().toImage();
    const QRectF circle = recording.circleRect();
    const QColor left = drawn.pixelColor(QPointF(circle.left() + 40, circle.center().y()).toPoint());
    const QColor right =
        drawn.pixelColor(QPointF(circle.right() - 40, circle.center().y()).toPoint());
    // Mirrored: the sand half on the left now.
    QVERIFY2(left.red() > left.blue() && right.blue() > right.red(),
             qPrintable(left.name() + QLatin1Char(' ') + right.name()));
    // Switch camera only on a locked recording with another camera.
    recording.setCanSwitchCamera(true);
    QVERIFY(!recording.showsSwitchCamera());
    recording.setLocked(true);
    QVERIFY(recording.showsSwitchCamera());
    auto* const switchCamera =
        recording.findChild<QAbstractButton*>(QStringLiteral("circleSwitchCamera"));
    QVERIFY(switchCamera);
    QCOMPARE(switchCamera->accessibleName(), AirStrings::text(Words::CircleSwitchCamera));
    QSignalSpy switching(&recording, &AirCircleRecording::switchCameraRequested);
    switchCamera->click();
    QCOMPARE(switching.count(), 1);
    QVERIFY(switchCamera->geometry().top() > circle.bottom());
    recording.setCanSwitchCamera(false);
    QVERIFY(!recording.showsSwitchCamera());
    // The preview: not mirrored, no Switch camera.
    recording.setCanSwitchCamera(true);
    recording.setStage(AirCircleRecording::Stage::Preview);
    QVERIFY(!recording.drawsMirrored());
    QVERIFY(!recording.showsSwitchCamera());
}

void TestCircleRecording::aClickSwitchesAndIsKeptAndSaidOnce()
{
    settings->setRecordsCircles(false);
    settings->setRecordSwitchSaid(false);
    form.reset(new CircleForm(*core, group.get(), *log, *dispatcher, *settings, *documents,
                              *smileys, style, messages, friendList, groupList));
    form->resize(720, 640);
    form->setVisible(true);
    QVERIFY(QTest::qWaitForWindowExposed(form.get()));
    QVERIFY(composer()->isCircleOffered());
    QCOMPARE(composer()->recordKind(), AirComposer::RecordKind::Voice);
    // The first switch: the camera, kept on this computer, the button lit, and once the note of
    // what a click and a hold do (a click recorded a voice note before).
    click(button());
    QCOMPARE(composer()->recordKind(), AirComposer::RecordKind::Circle);
    QVERIFY(settings->getRecordsCircles());
    QVERIFY(button()->isChecked());
    QCOMPARE(toastOver(form.get()), AirStrings::text(Words::RecordButtonHint));
    QVERIFY(settings->getRecordSwitchSaid());
    QVERIFY(!AirCircleRecorder::instance().isRecording());
    QVERIFY(!AirVoiceRecorder::instance().isRecording());
    AirToast::dismiss(form.get());
    QTRY_VERIFY(toastOver(form.get()).isEmpty());
    // Back to the microphone: said no more.
    QTRY_VERIFY(!button()->isChecked());
    click(button());
    QCOMPARE(composer()->recordKind(), AirComposer::RecordKind::Voice);
    QVERIFY(!settings->getRecordsCircles());
    QVERIFY(toastOver(form.get()).isEmpty());
    // Another chat's form shows what this computer keeps.
    settings->setRecordsCircles(true);
    form->setVisible(false);
    form->setVisible(true);
    QCOMPARE(composer()->recordKind(), AirComposer::RecordKind::Circle);
}

void TestCircleRecording::aHeldCircleGoesWhenLetGoWithItsTag()
{
    holdACircle();
    QTRY_VERIFY(overlay()->stage() == AirCircleRecording::Stage::Recording);
    QVERIFY(overlay()->drawsMirrored());
    // 1.65 s: no whole number of 30ths of a second, so the file's length is the next 30th.
    say(1650);
    QTRY_VERIFY(composer()->findChild<QLabel*>(QStringLiteral("composerRecordingTime"))->text()
                == QStringLiteral("0:01"));
    letGo(button());
    // The camera and the microphone close at once; the circle goes once it is written.
    QCOMPARE(camera.subscribers, 0);
    QVERIFY(!AirCircleRecorder::instance().isRecording());
    QCOMPARE(composer()->recordingStage(), AirComposer::RecordingStage::None);
    QTRY_VERIFY(!overlay());
    QTRY_COMPARE_WITH_TIMEOUT(form->sent.size(), 1, 20000);
    const QString path = form->sent.first().first;
    const QByteArray tag = form->sent.first().second;
    QVERIFY(QFile::exists(path));
    QVERIFY(path.startsWith(Air::videoMessageFolder(settings->getPaths().getAppDataDirPath())));
    const QString name = QFileInfo(path).fileName();
    QVERIFY2(QRegularExpression(QStringLiteral("^circle_[0-9a-f]{8}\\.mp4$")).match(name).hasMatch(),
             qPrintable(name));
    QCOMPARE(tag.size(), 32);
    QCOMPARE(tag.left(4), QByteArray("KQV\x01"));
    const Tag read = readTag(tag);
    QVERIFY(read.circle);
    QCOMPARE(read.side, 480);
    QVERIFY2(qAbs(read.durationMs - 1650) < 100, qPrintable(QString::number(read.durationMs)));
    // The length the file says, which the tail of a group's BEGIN says too.
    QCOMPARE(read.durationMs, Air::videoLengthMs(path));
    QCOMPARE(read.durationMs, 1666);
    QVERIFY(kindOf(name, QFileInfo(path).size(), tag).isCircle());
    QVERIFY(QFileInfo(path).size() <= capBytes);
    removeSent(path);
}

void TestCircleRecording::aCircleIntoAGroupWhereNobodyIsGoesIntoItsQueue()
{
    // KHANDAQ (MED-19, 13.12.2026): a group where nobody would get it yet (form->sendable false:
    // Send of a text waits) takes the circle into its queue, to go once someone can, as iOS and
    // the group's files do. It waited in its preview with Send, in memory only, and a quit lost it.
    form->sendable = false;
    // Held and let go: it goes at once.
    holdACircle();
    say(1200);
    letGo(button());
    QCOMPARE(camera.subscribers, 0);
    QTRY_COMPARE_WITH_TIMEOUT(form->sent.size(), 1, 20000);
    QVERIFY(readTag(form->sent.first().second).circle);
    QTRY_VERIFY(!overlay());
    QCOMPARE(composer()->recordingStage(), AirComposer::RecordingStage::None);

    // Locked, stopped and shown: Send of its preview goes, where Send of a text waits.
    holdACircle();
    moveBy(button(), QPoint(0, -AirRecordGesture::lockDistance - 4));
    letGo(button());
    say(1500);
    composer()->findChild<QAbstractButton*>(QStringLiteral("composerCircleStop"))->click();
    QTRY_COMPARE_WITH_TIMEOUT(overlay()->stage(), AirCircleRecording::Stage::Preview, 20000);
    auto* const send = composer()->findChild<QAbstractButton*>(QStringLiteral("composerSend"));
    QVERIFY(send);
    QVERIFY(send->isVisible());
    QVERIFY(send->isEnabled());
    send->click();
    QCOMPARE(form->sent.size(), 2);
    QVERIFY(readTag(form->sent.at(1).second).circle);
    QVERIFY(form->sent.at(1).second != form->sent.first().second);
    QTRY_VERIFY(!overlay());
    QCOMPARE(composer()->recordingStage(), AirComposer::RecordingStage::None);
    for (const auto& sent : form->sent) {
        removeSent(sent.first);
    }
}

/**
 * KHANDAQ (MED-19, 14.12.2026): a voice note into a group where nobody would get it yet goes into
 * the group's queue as a circle does, held and let go or by Send while recorded hands-free; it
 * waited with Send while the microphone kept recording, in memory only, and a quit lost it. While
 * it is recorded with its Send, the line under the field says that it waits, where it said that
 * Send waits (AirStrings::groupHintText, forQueue).
 */
void TestCircleRecording::aVoiceNoteIntoAGroupWhereNobodyIsGoesIntoItsQueue()
{
    form->sendable = false;
    form->nobodyOnline = true;
    const auto line = [this] {
        return composer()->findChild<QLabel*>(QStringLiteral("composerHint"))->text();
    };
    const QString sendWaits = AirStrings::text(AirStrings::Text::GroupHintNobody);
    const QString itWaits = AirStrings::text(AirStrings::Text::FileWaitsMembers);
    settings->setRecordsCircles(false);
    form->setVisible(false);
    form->setVisible(true);
    QCOMPARE(composer()->recordKind(), AirComposer::RecordKind::Voice);
    // Held and let go: it goes at once, once written.
    holdDown(button());
    QVERIFY(AirVoiceRecorder::instance().isRecordingFor(form.get()));
    QCOMPARE(line(), itWaits);
    say(1200);
    letGo(button());
    QTRY_COMPARE_WITH_TIMEOUT(form->voiceSent.size(), 1, 20000);
    QCOMPARE(line(), sendWaits);
    QVERIFY(!AirVoiceRecorder::instance().isRecording());
    QCOMPARE(composer()->recordingStage(), AirComposer::RecordingStage::None);

    // Hands-free: Send goes, where Send of a text waits.
    auto* const send = composer()->findChild<QAbstractButton*>(QStringLiteral("composerSend"));
    QVERIFY(send);
    holdDown(button());
    moveBy(button(), QPoint(0, -AirRecordGesture::lockDistance - 4));
    letGo(button());
    QCOMPARE(composer()->recordingStage(), AirComposer::RecordingStage::Locked);
    say(1200);
    QCOMPARE(line(), itWaits);
    QVERIFY(send->isVisible());
    QVERIFY(send->isEnabled());
    send->click();
    QTRY_COMPARE_WITH_TIMEOUT(form->voiceSent.size(), 2, 20000);
    QVERIFY(form->voiceSent.at(0) != form->voiceSent.at(1));
    QVERIFY(!AirVoiceRecorder::instance().isRecording());
    // Nothing recorded now: Send of a text waits again.
    QCOMPARE(composer()->recordingStage(), AirComposer::RecordingStage::None);
    QVERIFY(!send->isEnabled());
    QCOMPARE(line(), sendWaits);
    for (const QString& path : form->voiceSent) {
        QFile::remove(path);
    }
}

/**
 * KHANDAQ (MED-19, 14.12.2026): in a group where nobody would get a text now, the line under the
 * field says that what shows waits, while it goes into the group's queue: a circle in its preview
 * with its Send, and the question of files to send; once it went or the question closed, that Send
 * waits again (AirStrings::groupHintText, forQueue).
 */
void TestCircleRecording::whileWhatGoesIntoTheQueueShowsTheLineSaysItWaits()
{
    form->sendable = false;
    form->nobodyOnline = true;
    const auto line = [this] {
        return composer()->findChild<QLabel*>(QStringLiteral("composerHint"))->text();
    };
    const QString sendWaits = AirStrings::text(AirStrings::Text::GroupHintNobody);
    const QString itWaits = AirStrings::text(AirStrings::Text::FileWaitsMembers);

    holdACircle();
    moveBy(button(), QPoint(0, -AirRecordGesture::lockDistance - 4));
    letGo(button());
    say(1500);
    composer()->findChild<QAbstractButton*>(QStringLiteral("composerCircleStop"))->click();
    QTRY_COMPARE_WITH_TIMEOUT(overlay()->stage(), AirCircleRecording::Stage::Preview, 20000);
    QCOMPARE(line(), itWaits);
    composer()->findChild<QAbstractButton*>(QStringLiteral("composerSend"))->click();
    QCOMPARE(form->sent.size(), 1);
    QCOMPARE(line(), sendWaits);
    removeSent(form->sent.first().first);

    // Files go into the queue whoever is there: while their question is open, the line says so.
    QTemporaryDir files;
    QVERIFY(files.isValid());
    const QString paper = files.filePath(QStringLiteral("notes.txt"));
    QFile written(paper);
    QVERIFY(written.open(QIODevice::WriteOnly) && written.write("notes") == 5);
    written.close();
    QVERIFY(QMetaObject::invokeMethod(form.get(), "onPasteFiles",
                                      Q_ARG(QStringList, QStringList{paper})));
    AirDialog* dialog = nullptr;
    QTRY_VERIFY((dialog = form->window()->findChild<AirDialog*>()) != nullptr);
    QCOMPARE(line(), itWaits);
    dialog->cancel();
    QTRY_VERIFY(!form->window()->findChild<AirDialog*>());
    QTRY_COMPARE(line(), sendWaits);

    // The form goes while a question of its files is open, its child: the question going after the
    // form's own parts calls nothing of the form (it did, and crashed).
    QVERIFY(QMetaObject::invokeMethod(form.get(), "onPasteFiles",
                                      Q_ARG(QStringList, QStringList{paper})));
    QTRY_VERIFY(form->findChild<AirDialog*>() != nullptr);
    form.reset();
}

void TestCircleRecording::underASecondNothingGoes()
{
    holdACircle();
    say(600);
    letGo(button());
    QTRY_COMPARE(toastOver(form.get()), AirStrings::text(Words::RecordHoldTooShort));
    QTest::qWait(300);
    QVERIFY(form->sent.isEmpty());
    QTRY_VERIFY(!overlay());
    QCOMPARE(camera.subscribers, 0);
    // Nothing of it stays on the computer.
    const QDir folder(Air::videoMessageFolder(settings->getPaths().getAppDataDirPath()));
    QVERIFY2(folder.entryList(QDir::Files).isEmpty(),
             qPrintable(folder.entryList(QDir::Files).join(QStringLiteral(", "))));
}

void TestCircleRecording::aLockedCircleIsStoppedShownAndSent()
{
    holdACircle();
    moveBy(button(), QPoint(0, -AirRecordGesture::lockDistance - 4));
    QCOMPARE(composer()->recordingStage(), AirComposer::RecordingStage::Locked);
    letGo(button());
    // Locked: it goes on hands-free; Switch camera under the circle, Stop in the row.
    QVERIFY(AirCircleRecorder::instance().isRecordingFor(form.get()));
    say(800);
    auto* const switchCamera =
        overlay()->findChild<QAbstractButton*>(QStringLiteral("circleSwitchCamera"));
    QTRY_VERIFY(switchCamera->isVisible());
    switchCamera->click();
    QCOMPARE(switches, 1);
    say(1000);
    auto* const stop = composer()->findChild<QAbstractButton*>(QStringLiteral("composerCircleStop"));
    QVERIFY(stop->isVisible());
    stop->click();
    QCOMPARE(camera.subscribers, 0);
    QCOMPARE(composer()->recordingStage(), AirComposer::RecordingStage::Preview);
    // The preview plays the file, not mirrored; nothing goes until Send.
    QTRY_COMPARE_WITH_TIMEOUT(overlay()->stage(), AirCircleRecording::Stage::Preview, 20000);
    QVERIFY(!overlay()->drawsMirrored());
    const QString path = overlay()->previewPath();
    QVERIFY(QFile::exists(path));
    QTRY_VERIFY(AirCirclePlayer::instance().mode(path) == AirCirclePlayer::Mode::Sound);
    QVERIFY(form->sent.isEmpty());
    auto* const send = composer()->findChild<QWidget*>(QStringLiteral("composerSend"));
    QVERIFY(send->isVisible());
    // Send (the group of the test has nobody online, so its button waits: the signal of Send).
    emit composer()->voiceSendRequested();
    QCOMPARE(form->sent.size(), 1);
    QCOMPARE(form->sent.first().first, path);
    const Tag read = readTag(form->sent.first().second);
    QVERIFY(read.circle);
    QVERIFY2(qAbs(read.durationMs - 1800) < 100, qPrintable(QString::number(read.durationMs)));
    QTRY_VERIFY(!overlay());
    QCOMPARE(composer()->recordingStage(), AirComposer::RecordingStage::None);
    QCOMPARE(AirCirclePlayer::instance().mode(path), AirCirclePlayer::Mode::Rest);
    removeSent(path);
}

void TestCircleRecording::deleteAndSlideToCancelSendNothing()
{
    // Delete in the preview: the file goes, nothing is sent.
    holdACircle();
    moveBy(button(), QPoint(0, -AirRecordGesture::lockDistance - 4));
    letGo(button());
    say(1500);
    composer()->findChild<QAbstractButton*>(QStringLiteral("composerCircleStop"))->click();
    QTRY_COMPARE_WITH_TIMEOUT(overlay()->stage(), AirCircleRecording::Stage::Preview, 20000);
    const QString path = overlay()->previewPath();
    QVERIFY(QFile::exists(path));
    auto* const trash = composer()->findChild<QAbstractButton*>(QStringLiteral("composerVoiceCancel"));
    QCOMPARE(trash->accessibleName(), AirStrings::text(Words::CircleDelete));
    trash->click();
    // KHANDAQ (13.12.2026): removed off the window's thread, tried again while held.
    QTRY_VERIFY(!QFile::exists(path));
    QTRY_VERIFY(!overlay());
    QVERIFY(form->sent.isEmpty());

    // Slid to the start edge while held: cancelled, the devices closed, nothing written.
    holdACircle();
    say(1500);
    moveBy(button(), QPoint(-AirRecordGesture::cancelDistance - 4, 0));
    QVERIFY(!AirCircleRecorder::instance().isRecording());
    QCOMPARE(camera.subscribers, 0);
    QTRY_VERIFY(!overlay());
    letGo(button());
    QTest::qWait(300);
    QVERIFY(form->sent.isEmpty());
    // The trash of a locked recording, and Esc, drop it too.
    holdACircle();
    moveBy(button(), QPoint(0, -AirRecordGesture::lockDistance - 4));
    letGo(button());
    say(1200);
    trash->click();
    QVERIFY(!AirCircleRecorder::instance().isRecording());
    QTRY_VERIFY(!overlay());
    QTest::qWait(300);
    QVERIFY(form->sent.isEmpty());
    const QDir folder(Air::videoMessageFolder(settings->getPaths().getAppDataDirPath()));
    QVERIFY2(folder.entryList(QDir::Files).isEmpty(),
             qPrintable(folder.entryList(QDir::Files).join(QStringLiteral(", "))));
}

/**
 * KHANDAQ (13.12.2026): a preview deleted while a read of it runs past the player's short wait
 * (a loaded machine) still goes, once that read lets go of it: its removal is tried again off the
 * window's thread. Removed once, right after the release, it stayed where an open file cannot be
 * removed (Windows; here the folder refuses while the file is open).
 */
void TestCircleRecording::aPreviewDeletedWhileItsReadLingersGoesAfterIt()
{
    holdACircle();
    moveBy(button(), QPoint(0, -AirRecordGesture::lockDistance - 4));
    letGo(button());
    say(1500);
    // The preview's reads hold its file a second once open, past the release's wait.
    ReadsLinger linger(1000);
    composer()->findChild<QAbstractButton*>(QStringLiteral("composerCircleStop"))->click();
    QTRY_COMPARE_WITH_TIMEOUT(overlay()->stage(), AirCircleRecording::Stage::Preview, 20000);
    const QString path = overlay()->previewPath();
    QVERIFY(QFile::exists(path));
    // Its first read holds it, and lingers.
    QTRY_VERIFY_WITH_TIMEOUT(openHere(path), 20000);
    RemovalRefusedWhileOpen refused(path);
    composer()->findChild<QAbstractButton*>(QStringLiteral("composerVoiceCancel"))->click();
    QTRY_VERIFY(!overlay());
    QVERIFY(form->sent.isEmpty());
    QTRY_VERIFY_WITH_TIMEOUT(!QFile::exists(path), 10000);
}

void TestCircleRecording::aKeyRecordsHandsFree()
{
    QAbstractButton* const voice = button();
    voice->setFocus();
    QTest::keyClick(voice, Qt::Key_Space);
    QVERIFY(AirCircleRecorder::instance().isRecordingFor(form.get()));
    QCOMPARE(composer()->recordingStage(), AirComposer::RecordingStage::Locked);
    camera.push(card(QSize(640, 480)));
    say(1200);
    // Enter stops it and shows it; Esc drops it.
    auto* const stop = composer()->findChild<QWidget*>(QStringLiteral("composerCircleStop"));
    QVERIFY(stop->hasFocus());
    QTest::keyClick(stop, Qt::Key_Return);
    QTRY_COMPARE_WITH_TIMEOUT(overlay()->stage(), AirCircleRecording::Stage::Preview, 20000);
    const QString path = overlay()->previewPath();
    QTest::keyClick(composer(), Qt::Key_Escape);
    // KHANDAQ (13.12.2026): removed off the window's thread, tried again while held.
    QTRY_VERIFY(!QFile::exists(path));
    QVERIFY(form->sent.isEmpty());
}

/**
 * KHANDAQ (task 26, the Windows and Linux pass of 08.12.2026): a camera that gives no picture, as on
 * a computer without one (its open fails at once) or one another app holds (no picture in time),
 * says "The video message could not be recorded." (section 1). The recording's end closed the live
 * circle before the failure was told, and the words were never said: holding the button did nothing
 * visible.
 */
void TestCircleRecording::aCameraThatGivesNoPictureSaysSoAndSendsNothing()
{
    AirCircleRecorder& recorder = AirCircleRecorder::instance();
    const QString words = AirStrings::text(Words::CircleFailed);
    // Another conversation's form, which recorded nothing, says nothing.
    CircleForm other(*core, group.get(), *log, *dispatcher, *settings, *documents, *smileys, style,
                     messages, friendList, groupList);
    other.resize(720, 640);
    other.setVisible(true);
    QVERIFY(QTest::qWaitForWindowExposed(&other));

    // Held, and the camera does not open (CameraSource::openFailed comes queued).
    QAbstractButton* const voice = button();
    holdDown(voice);
    // The hold starts once its timer runs, which a loaded machine may run late.
    QTRY_VERIFY(recorder.isRecordingFor(form.get()));
    QVERIFY(overlay() && overlay()->isVisible());
    QTimer::singleShot(0, &recorder, [&recorder] { recorder.cameraFailed(); });
    QTRY_COMPARE(toastOver(form.get()), words);
    QVERIFY(!recorder.isRecording());
    QCOMPARE(camera.subscribers, 0);
    QTRY_VERIFY(!overlay() || !overlay()->isVisible());
    QCOMPARE(composer()->recordingStage(), AirComposer::RecordingStage::None);
    QVERIFY(toastOver(&other).isEmpty());
    letGo(voice);
    QCOMPARE(composer()->recordingStage(), AirComposer::RecordingStage::None);
    QTest::qWait(300);
    QVERIFY(form->sent.isEmpty());
    AirToast::dismiss(form.get());
    QTRY_VERIFY(toastOver(form.get()).isEmpty());

    // Hands-free, and no picture comes in time: the wait for the first picture runs out.
    voice->setFocus();
    QTest::keyClick(voice, Qt::Key_Space);
    QVERIFY(recorder.isRecordingFor(form.get()));
    QCOMPARE(composer()->recordingStage(), AirComposer::RecordingStage::Locked);
    say(600);
    recorder.cameraFailed();
    QTRY_COMPARE(toastOver(form.get()), words);
    QVERIFY(!recorder.isRecording());
    QCOMPARE(camera.subscribers, 0);
    QTRY_VERIFY(!overlay() || !overlay()->isVisible());
    // The row of a locked recording does not stay for one that is not there.
    QCOMPARE(composer()->recordingStage(), AirComposer::RecordingStage::None);
    QVERIFY(toastOver(&other).isEmpty());
    QTest::qWait(300);
    QVERIFY(form->sent.isEmpty());
}

void TestCircleRecording::accessIsAskedAndTheNextHoldRecords()
{
    // Not asked yet: the first hold asks, the camera first, then the microphone, and records
    // nothing; the next hold records.
    access.insert(static_cast<int>(MediaAccess::Device::Camera), MediaAccess::State::Undecided);
    access.insert(static_cast<int>(MediaAccess::Device::Microphone),
                  MediaAccess::State::Undecided);
    holdDown(button());
    QTRY_COMPARE(asked, 2);
    QVERIFY(!AirCircleRecorder::instance().isRecording());
    QCOMPARE(camera.subscribers, 0);
    letGo(button());
    QCOMPARE(composer()->recordingStage(), AirComposer::RecordingStage::None);
    holdACircle();
    say(1100);
    letGo(button());
    QTRY_COMPARE_WITH_TIMEOUT(form->sent.size(), 1, 20000);
    removeSent(form->sent.first().first);
    form->sent.clear();

    // Refused: the words with Open Settings, and nothing is recorded.
    access.insert(static_cast<int>(MediaAccess::Device::Camera), MediaAccess::State::Denied);
    holdDown(button());
    QVERIFY(!AirCircleRecorder::instance().isRecording());
    letGo(button());
    AirDialog* const dialog = dialogOver(form.get());
    QVERIFY(dialog);
    QVERIFY(says(dialog, AirStrings::text(Words::CircleAccess)));
    QCOMPARE(camera.subscribers, 0);
}

void TestCircleRecording::aHeldVoiceNoteToo()
{
    settings->setRecordsCircles(false);
    form->setVisible(false);
    form->setVisible(true);
    QCOMPARE(composer()->recordKind(), AirComposer::RecordKind::Voice);
    holdDown(button());
    QVERIFY(AirVoiceRecorder::instance().isRecordingFor(form.get()));
    QCOMPARE(composer()->recordingStage(), AirComposer::RecordingStage::Held);
    QTRY_VERIFY(!overlay());
    QCOMPARE(camera.subscribers, 0);
    say(400);
    letGo(button());
    // Under a second: the hint of the hold, nothing sent.
    QCOMPARE(toastOver(form.get()), AirStrings::text(Words::RecordHoldTooShort));
    QVERIFY(!AirVoiceRecorder::instance().isRecording());
    QCOMPARE(composer()->recordingStage(), AirComposer::RecordingStage::None);
    // Locked by sliding up: the bar of a note recorded hands-free, as before.
    holdDown(button());
    moveBy(button(), QPoint(0, -AirRecordGesture::lockDistance - 4));
    letGo(button());
    QVERIFY(AirVoiceRecorder::instance().isRecordingFor(form.get()));
    QCOMPARE(composer()->recordingStage(), AirComposer::RecordingStage::Locked);
    QVERIFY(composer()->findChild<QWidget*>(QStringLiteral("composerVoicePause"))->isVisible());
    composer()->findChild<QAbstractButton*>(QStringLiteral("composerVoiceCancel"))->click();
    QVERIFY(!AirVoiceRecorder::instance().isRecording());
}

/**
 * KHANDAQ (MED-19, docs/VIDEO-MESSAGES.md section 5, as iOS's PlayNext.recordingStarts): a voice
 * note that starts recording pauses a circle that plays with sound where it stands, as a second tap
 * pauses it (the microphone would hear it); a muted autoplay goes on.
 */
void TestCircleRecording::aVoiceNotePausesACircleThatPlaysWithSound()
{
    settings->setRecordsCircles(false);
    form->setVisible(false);
    form->setVisible(true);
    QCOMPARE(composer()->recordKind(), AirComposer::RecordKind::Voice);
    QTemporaryDir files;
    QVERIFY(files.isValid());
    const QString circle = files.filePath(QStringLiteral("circle_3a0c0007.mp4"));
    QVERIFY(QFile::copy(QStringLiteral(":/videos/circle-two-seconds.mp4"), circle));
    AirCirclePlayer& circles = AirCirclePlayer::instance();
    circles.toggle(circle, QByteArray(), false);
    QCOMPARE(circles.mode(circle), AirCirclePlayer::Mode::Sound);
    holdDown(button());
    QVERIFY(AirVoiceRecorder::instance().isRecordingFor(form.get()));
    QCOMPARE(circles.mode(circle), AirCirclePlayer::Mode::Paused);
    letGo(button());
    QVERIFY(!AirVoiceRecorder::instance().isRecording());
    // Paused, it stays so: the next hold leaves it where it stood.
    holdDown(button());
    QCOMPARE(circles.mode(circle), AirCirclePlayer::Mode::Paused);
    letGo(button());

    // A circle that autoplays, muted, makes no sound for the microphone: it goes on.
    circles.stopAll();
    circles.setAutoplay(circle);
    const AirCirclePlayer::Mode autoplay = circles.mode(circle);
    holdDown(button());
    QVERIFY(AirVoiceRecorder::instance().isRecordingFor(form.get()));
    QCOMPARE(circles.mode(circle), autoplay);
    letGo(button());
    circles.stopAll();
}

void TestCircleRecording::theGroupTakesTheCircleUnderItsTag()
{
    // The way of the group's files, as an item of an album goes: its tag is the file's id.
    QByteArray id;
    QString wentName;
    connect(core.get(), &Core::groupFileSendStarted, this,
            [&id, &wentName](int, const QString& fileName, const QString&, qint64,
                             const QByteArray& fileId, const QString&) {
                id = fileId;
                wentName = fileName;
            });
    form->passOn = true;
    holdACircle();
    say(1300);
    letGo(button());
    QTRY_COMPARE_WITH_TIMEOUT(form->sent.size(), 1, 20000);
    const QByteArray tag = form->sent.first().second;
    if (id.isEmpty()) {
        // A group of a core that never went online takes no packets: the refusal says so.
        AirDialog* const dialog = dialogOver(form.get());
        if (dialog) {
            QVERIFY(says(dialog, AirStrings::text(Words::FileGroupNotConnected)));
        }
        removeSent(form->sent.first().first);
        QSKIP("The group of the test takes no packets now: the queue refused it, as any file");
    }
    QCOMPARE(id, tag);
    QCOMPARE(wentName, QFileInfo(form->sent.first().first).fileName());
    QVERIFY(core->cancelGroupFileSend(id));
}

/**
 * KHANDAQ (task 30, docs/VIDEO-MESSAGES.md sections 1 and 4): Saved Messages switch the button to
 * the camera as any chat does (it stayed the microphone there before), and a circle held and let go
 * there is kept as a saved file whose id is its tag: in the folder of saved files, round in the log
 * as one of ours with nothing of a transfer, its recording gone, nothing sent.
 */
void TestCircleRecording::savedMessagesKeepACircleUnderItsTag()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString saved = QDir::cleanPath(dir.filePath(QStringLiteral("me.saved")));
    NotesDispatcher notes(nullptr);
    notes.setSavedFolder(saved);
    const std::unique_ptr<SessionChatLog> notesLog =
        makeNotesLog(nullptr, notes, *core, friendList, groupList);
    NotesChat chat;
    NotesForm notesForm(*core, chat, *notesLog, notes, *documents, *smileys, *settings, style,
                        messages, friendList, groupList);
    notesForm.resize(720, 640);
    notesForm.setVisible(true);
    QVERIFY(QTest::qWaitForWindowExposed(&notesForm));
    AirComposer* const field = notesForm.findChild<AirComposer*>(QStringLiteral("airComposer"));
    QAbstractButton* const voice =
        notesForm.findChild<QAbstractButton*>(QStringLiteral("composerVoice"));
    QVERIFY(field && voice && voice->isVisible());
    QVERIFY2(field->isCircleOffered(), "the button of Saved Messages does not switch to the camera");
    QCOMPARE(field->recordKind(), AirComposer::RecordKind::Circle);

    const QDir recordings(Air::videoMessageFolder(settings->getPaths().getAppDataDirPath()));
    const QStringList recordedBefore =
        recordings.entryList({QStringLiteral("circle_*.mp4")}, QDir::Files);
    const ChatLogIdx before = notesLog->getNextIdx();
    holdDown(voice);
    QVERIFY(AirCircleRecorder::instance().isRecordingFor(&notesForm));
    camera.push(card(QSize(640, 480)));
    say(1400);
    letGo(voice);
    QCOMPARE(camera.subscribers, 0);
    QTRY_COMPARE_WITH_TIMEOUT(notesLog->getNextIdx(), ChatLogIdx(before.get() + 1), 20000);

    const ChatLogItem& item = notesLog->at(before);
    QCOMPARE(item.getContentType(), ChatLogItem::ContentType::fileTransfer);
    const ToxFile& file = item.getContentAsFile().file;
    const Tag read = readTag(file.resumeFileId);
    QVERIFY2(read.circle, file.resumeFileId.toHex().constData());
    QCOMPARE(read.side, 480);
    QVERIFY2(qAbs(read.durationMs - 1400) < 100, qPrintable(QString::number(read.durationMs)));
    // Kept, not sent: a copy in the folder of saved files, whole, as ours.
    QCOMPARE(QDir::cleanPath(QFileInfo(file.filePath).absolutePath()), saved);
    const QString name = QFileInfo(file.filePath).fileName();
    QVERIFY2(QRegularExpression(QStringLiteral("^circle_[0-9a-f]{8}\\.mp4$")).match(name).hasMatch(),
             qPrintable(name));
    QVERIFY(QFile::exists(file.filePath));
    QCOMPARE(read.durationMs, Air::videoLengthMs(file.filePath));
    QVERIFY(kindOf(name, QFileInfo(file.filePath).size(), file.resumeFileId).isCircle());
    QCOMPARE(file.direction, ToxFile::SENDING);
    QCOMPARE(file.status, ToxFile::FINISHED);
    // The recording did not stay beside its copy (section 6).
    QTRY_COMPARE(recordings.entryList({QStringLiteral("circle_*.mp4")}, QDir::Files), recordedBefore);

    // Round in the log as one of ours: its tile, its file there to play, no ring of a transfer. The
    // entries of a transcript live in its scene, so they are no children of the form.
    AirCircleTile* tile = nullptr;
    QTRY_VERIFY([&] {
        for (QWidget* const widget : QApplication::allWidgets()) {
            auto* const entry = qobject_cast<FileTransferWidget*>(widget);
            if (entry && entry->file().resumeFileId == file.resumeFileId && entry->circleTile()) {
                tile = entry->circleTile();
            }
        }
        return tile != nullptr;
    }());
    QVERIFY(!tile->showsUnreadDot());
    QCOMPARE(QDir::cleanPath(tile->path()), QDir::cleanPath(file.filePath));
    QVERIFY(tile->ringShare() < 0);
    notes.setSavedFolder(QString());
}

/**
 * KHANDAQ (task 30, docs/VIDEO-MESSAGES.md section 2, vectors "uprights"): a computer's camera gives
 * its pictures upright and the desktop turns nothing (the turn 0 of the vectors): the file a circle
 * makes on the form's whole way stands as the camera's picture, never mirrored, and only the live
 * circle, the computer's camera facing the person as a front camera does, shows it mirrored.
 */
void TestCircleRecording::theFileStandsAsTheCameraGivesItAndOnlyTheLiveCircleIsMirrored()
{
    int checked = 0;
    for (const QJsonValue& value : vectorCases(QStringLiteral("uprights"))) {
        const QJsonObject vector = value.toObject();
        if (vector.value(QStringLiteral("turn")).toInt() != 0) {
            continue;
        }
        const QString name = vector.value(QStringLiteral("case")).toString();
        const QJsonObject sensor = vector.value(QStringLiteral("sensor")).toObject();
        const QJsonObject file = vector.value(QStringLiteral("file")).toObject();
        form->sent.clear();
        holdDown(button());
        QVERIFY(AirCircleRecorder::instance().isRecordingFor(form.get()));
        QVERIFY(overlay() && overlay()->isVisible());
        camera.push(quarters(QSize(640, 480), sensor));
        QTRY_VERIFY(!AirCircleRecorder::instance().picture().isNull());
        QTest::qWait(200);
        // The live circle: the camera's picture as a mirror shows it, for a camera facing the person.
        if (vector.value(QStringLiteral("camera")).toString() == QLatin1String("front")) {
            const QImage live = overlay()->grab().toImage();
            QCOMPARE(cornersOf(live, overlay()->circleRect()),
                     vector.value(QStringLiteral("live")).toObject());
        }
        say(1200);
        letGo(button());
        QTRY_COMPARE_WITH_TIMEOUT(form->sent.size(), 1, 20000);
        const QString path = form->sent.first().first;
        const AirVideoFrame::Picture first = AirVideoFrame::firstPicture(path, QSize(480, 480));
        QCOMPARE(first.shape, QSize(480, 480));
        const QJsonObject read = cornersOf(first.image, QRectF(0, 0, 480, 480));
        QVERIFY2(read == file, qPrintable(name + QStringLiteral(": ")
                                          + QString::fromUtf8(QJsonDocument(read).toJson(QJsonDocument::Compact))));
        QFile::remove(path);
        ++checked;
    }
    QCOMPARE(checked, 2);
}

/**
 * With KHANDAQ_CIRCLE_REC_SHOTS naming a folder: the first switch with its note, a circle held,
 * locked with Switch camera, its preview, and a voice note held; en and ar, light and dark.
 */
void TestCircleRecording::recordingShots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_CIRCLE_REC_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_CIRCLE_REC_SHOTS names no folder");
    }
    QVERIFY(QDir().mkpath(folder));
    const auto save = [this, &folder](const QString& name) {
        QVERIFY(form->window()->grab().save(QDir(folder).filePath(name + QStringLiteral(".png"))));
    };
    for (const QString& language : {QStringLiteral("en"), QStringLiteral("ar")}) {
        Translator::translate(language);
        const bool rightToLeft = language == QLatin1String("ar");
        QGuiApplication::setLayoutDirection(rightToLeft ? Qt::RightToLeft : Qt::LeftToRight);
        for (const bool dark : {false, true}) {
            settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
            AirStyle::instance().follow(*settings, style, nullptr);
            const QString suffix = language + (dark ? QStringLiteral("-dark") : QStringLiteral("-light"));
            settings->setRecordsCircles(false);
            settings->setRecordSwitchSaid(false);
            form.reset(new CircleForm(*core, group.get(), *log, *dispatcher, *settings,
                                      *documents, *smileys, style, messages, friendList,
                                      groupList));
            form->resize(720, 640);
            form->setVisible(true);
            QVERIFY(QTest::qWaitForWindowExposed(form.get()));
            save(QStringLiteral("0-before-") + suffix);
            // The first click: the camera, lit, and its note.
            click(button());
            QTest::qWait(300);
            save(QStringLiteral("1-switched-") + suffix);
            AirToast::dismiss(form.get());
            QTRY_VERIFY(!button()->isChecked());
            // Held, with the lock above the button.
            holdACircle();
            say(4200);
            QTest::qWait(250);
            save(QStringLiteral("2-circle-held-") + suffix);
            // Locked: Switch camera, Stop and the trash.
            moveBy(button(), QPoint(0, -AirRecordGesture::lockDistance - 4));
            letGo(button());
            say(3000);
            QTest::qWait(250);
            save(QStringLiteral("3-circle-locked-") + suffix);
            // Its preview with Send and Delete.
            composer()->findChild<QAbstractButton*>(QStringLiteral("composerCircleStop"))->click();
            QTRY_COMPARE_WITH_TIMEOUT(overlay()->stage(), AirCircleRecording::Stage::Preview,
                                      20000);
            QTest::qWait(1200);
            save(QStringLiteral("4-circle-preview-") + suffix);
            composer()->findChild<QAbstractButton*>(QStringLiteral("composerVoiceCancel"))->click();
            // A voice note held.
            click(button());
            AirToast::dismiss(form.get());
            QTRY_VERIFY(!button()->isChecked());
            holdDown(button());
            say(2400);
            QTest::qWait(250);
            save(QStringLiteral("5-voice-held-") + suffix);
            letGo(button());
            AirVoiceRecorder::instance().cancel();
        }
    }
    Translator::translate(QStringLiteral("en"));
    QGuiApplication::setLayoutDirection(Qt::LeftToRight);
    settings->setThemeMode(Settings::ThemeMode::Light);
    AirStyle::instance().follow(*settings, style, nullptr);
    form->sent.clear();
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
    TestCircleRecording test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "circlerecording_test.moc"
