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

// KHANDAQ (voice knob, 29.11.2026): the knob of a voice note in the transcript. The pointer drags
// it from the press on its wave to the release, and the transcript selects nothing meanwhile and
// counts no click (ChatWidget, FileTransferWidget::holdsPointer); words select as before.

#include "src/chatlog/chatline.h"
#include "src/chatlog/chatlinecontentproxy.h"
#include "src/chatlog/chatwidget.h"
#include "src/chatlog/content/filetransferwidget.h"
#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/core/toxfile.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/airvoiceencoder.h"
#include "src/model/air/airvoiceseek.h"
#include "src/model/friend.h"
#include "src/model/sessionchatlog.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/widget/air/airmediaparts.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoresettings.h"

#include <QApplication>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QFileInfo>
#include <QGraphicsProxyWidget>
#include <QMouseEvent>
#include <QScrollBar>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QVBoxLayout>
#include <QtTest/QtTest>

#include <cmath>
#include <memory>
#include <tuple>
#include <vector>

namespace {
ToxPk keyOf(uint8_t fill)
{
    uint8_t bytes[ToxPk::size];
    std::fill(std::begin(bytes), std::end(bytes), fill);
    return ToxPk(bytes);
}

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

Message textAt(const QString& content, qint64 timeMs)
{
    Message message;
    message.content = content;
    message.isAction = false;
    message.timestamp = QDateTime::fromMSecsSinceEpoch(timeMs);
    return message;
}

/** The half of the knob held, which the track of the knob keeps off each edge of the wave. */
constexpr qreal knobInset = Air::VoiceSeek::heldKnobPx / 2.0;

/** The length of the track of the knob on wave, in pixels. */
qreal trackOf(const AirVoiceWave& wave)
{
    return wave.width() - 2 * knobInset;
}
} // namespace

class TestChatVoiceKnob : public QObject
{
    Q_OBJECT
public:
    explicit TestChatVoiceKnob(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void cleanupTestCase();
    void cleanup();

    void aDragOfTheKnobSelectsNothingAndLeavesTheNoteThere();
    void aClickOnTheKnobIsNoClickOfTheTranscript();
    void overTheWaveThePointerSaysItMoves();

private:
    /** A chat with a person: words, their voice note of twelve seconds, words. */
    void open();
    /** Waits until the view lays its lines out no more: it does so on a timer. */
    void settle();
    FileTransferWidget* noteEntry() const;
    /** The point of the viewport at share of the wave of the note, from its start edge. */
    QPoint wavePoint(double share) const;
    /** The point of the viewport in the middle of the words of a message. */
    QPoint wordsPoint(const QString& words) const;
    void sendMouse(QEvent::Type type, const QPoint& at);
    void click(const QPoint& at);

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
    QTemporaryDir notes;
    QString notePath;
    std::unique_ptr<SessionChatLog> log;
    std::unique_ptr<QWidget> host;
    ChatWidget* view = nullptr;
    const ToxPk person = keyOf(0x22);
    uint32_t nextDispatch = 0;
};

void TestChatVoiceKnob::initTestCase()
{
    // A Settings reads and writes the settings file of the Khandaq of this computer: it is made
    // only when that file lies in the home of the test.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/')) || !notes.isValid()
        || !AirVoiceEncoder::canEncode()) {
        return;
    }
    // The note of the person, written as the phones write theirs: twelve seconds of a tone.
    constexpr double pi = 3.14159265358979323846;
    std::vector<int16_t> samples(48000 * 12);
    for (size_t index = 0; index < samples.size(); ++index) {
        const double phase = 2.0 * pi * 440.0 * static_cast<double>(index) / 48000.0;
        samples[index] = static_cast<int16_t>(8000.0 * std::sin(phase));
    }
    notePath = notes.filePath(QStringLiteral("voice_0a1b2c3d.file.m4a"));
    QVERIFY(AirVoiceEncoder::encode(samples, 48000, notePath));

    settings.reset(new Settings(messages));
    settings->setUseEmoticons(false);
    smileys.reset(new SmileyPack(*settings));
    std::ignore = smileys->getEmoticons();
    documents.reset(new DocumentCache(*smileys, *settings));
    settings->setThemeMode(Settings::ThemeMode::Light);
    AirStyle::instance().follow(*settings, style, nullptr);
    Friend* const maryam = friendList.addFriend(0, person, *settings);
    QVERIFY(maryam);
    maryam->setName(QStringLiteral("Maryam"));
    // A core that is never started or told of a node: it stays off every network.
    core = Core::makeToxCore({}, coreSettings, noNodes);
}

void TestChatVoiceKnob::cleanupTestCase()
{
    core.reset();
    documents.reset();
    smileys.reset();
    settings.reset();
}

void TestChatVoiceKnob::cleanup()
{
    view = nullptr;
    host.reset();
    log.reset();
    AirVoicePlayer::instance().stop();
}

void TestChatVoiceKnob::open()
{
    QVERIFY(core);
    log.reset(new SessionChatLog(*core, friendList, groupList));
    const qint64 start = QDateTime::currentMSecsSinceEpoch() - 3600000LL;
    for (int i = 0; i < 6; ++i) {
        const QString words = QStringLiteral("Words of entry %1.").arg(i);
        if (i % 2 == 0) {
            log->onMessageReceived(person, textAt(words, start + i * 60000LL));
        } else {
            const DispatchedMessageId id(nextDispatch++);
            log->onMessageSent(id, textAt(words, start + i * 60000LL));
            log->onMessageComplete(id);
        }
    }
    // The note came whole: it is here, ready to be heard.
    ToxFile note(7, 0, QFileInfo(notePath).fileName(), notePath,
                 static_cast<uint64_t>(QFileInfo(notePath).size()), ToxFile::RECEIVING);
    log->onFileUpdated(person, note);
    note.status = ToxFile::FINISHED;
    log->onFileUpdated(person, note);
    log->onMessageReceived(person, textAt(QStringLiteral("The newest words."), start + 600000LL));

    host.reset(new QWidget());
    auto* const layout = new QVBoxLayout(host.get());
    layout->setContentsMargins(0, 0, 0, 0);
    view = new ChatWidget(*log, *core, *documents, *smileys, *settings, style, messages,
                          host.get(), ChatWidget::Kind::Person);
    layout->addWidget(view);
    host->resize(560, 640);
    host->show();
    QVERIFY(QTest::qWaitForWindowExposed(host.get()));
    settle();
    FileTransferWidget* const entry = noteEntry();
    const AirVoiceWave* const wave = entry ? entry->findChild<AirVoiceWave*>() : nullptr;
    if (!wave) {
        QFAIL("The transcript shows no voice note");
    }
    QVERIFY(wave->isVisible());
    QVERIFY(wave->isEnabled());
    QVERIFY(wave->length() > 11000);
    QVERIFY(trackOf(*wave) > 40);
}

void TestChatVoiceKnob::settle()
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

FileTransferWidget* TestChatVoiceKnob::noteEntry() const
{
    for (const ChatLine::Ptr& line : view->spokenLines()) {
        // A file stands in the second part of its entry, under its author (renderFile).
        const auto* const proxy =
            line ? qobject_cast<ChatLineContentProxy*>(line->getContent(1)) : nullptr;
        if (auto* const entry =
                proxy ? qobject_cast<FileTransferWidget*>(proxy->getWidget()) : nullptr) {
            return entry;
        }
    }
    return nullptr;
}

QPoint TestChatVoiceKnob::wavePoint(double share) const
{
    FileTransferWidget* const entry = noteEntry();
    const AirVoiceWave* const wave = entry ? entry->findChild<AirVoiceWave*>() : nullptr;
    if (!wave || !entry->graphicsProxyWidget()) {
        return QPoint(-1, -1);
    }
    const QPoint inWave(static_cast<int>(std::lround(knobInset + share * trackOf(*wave))),
                        wave->height() / 2);
    const QPointF inEntry(wave->mapTo(entry, inWave));
    return view->mapFromScene(entry->graphicsProxyWidget()->mapToScene(inEntry));
}

QPoint TestChatVoiceKnob::wordsPoint(const QString& words) const
{
    for (const ChatLine::Ptr& line : view->spokenLines()) {
        const ChatLineContent* const body = line ? line->getContent(1) : nullptr;
        if (body && body->getSpokenText().contains(words)) {
            return view->mapFromScene(body->sceneBoundingRect().center());
        }
    }
    return QPoint(-1, -1);
}

void TestChatVoiceKnob::sendMouse(QEvent::Type type, const QPoint& at)
{
    const Qt::MouseButton button = type == QEvent::MouseMove ? Qt::NoButton : Qt::LeftButton;
    const Qt::MouseButtons buttons =
        type == QEvent::MouseButtonRelease ? Qt::MouseButtons() : Qt::MouseButtons(Qt::LeftButton);
    QMouseEvent event(type, at, view->viewport()->mapToGlobal(at), button, buttons, Qt::NoModifier);
    QCoreApplication::sendEvent(view->viewport(), &event);
}

void TestChatVoiceKnob::click(const QPoint& at)
{
    sendMouse(QEvent::MouseButtonPress, at);
    sendMouse(QEvent::MouseButtonRelease, at);
}

void TestChatVoiceKnob::aDragOfTheKnobSelectsNothingAndLeavesTheNoteThere()
{
    if (!core) {
        QSKIP("No home of the test's own or no AAC encoder, for a transcript with a voice note");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    FileTransferWidget* const entry = noteEntry();
    AirVoiceNote* const note = entry ? entry->findChild<AirVoiceNote*>() : nullptr;
    AirVoiceWave* const wave = entry ? entry->findChild<AirVoiceWave*>() : nullptr;
    if (!note || !wave) {
        QFAIL("The transcript shows no voice note");
    }
    const AirVoicePlayer& player = AirVoicePlayer::instance();
    const qreal onePixel = 1.0 / trackOf(*wave);
    const int scrolled = view->verticalScrollBar()->value();
    QVERIFY(view->viewport()->rect().contains(wavePoint(0.25)));
    QVERIFY(view->viewport()->rect().contains(wavePoint(0.75)));

    // The knob takes the press and follows the pointer, well past the distance that starts a
    // selection; the transcript selects nothing and stays.
    sendMouse(QEvent::MouseButtonPress, wavePoint(0.25));
    QVERIFY(note->isSeeking());
    QVERIFY(entry->holdsPointer());
    for (const double share : {0.3, 0.45, 0.6, 0.75}) {
        sendMouse(QEvent::MouseMove, wavePoint(share));
        QVERIFY(note->isSeeking());
        QVERIFY(!view->hasTextToBeCopied());
        QVERIFY(qAbs(wave->played() - share) <= 2 * onePixel);
    }
    sendMouse(QEvent::MouseButtonRelease, wavePoint(0.75));
    QVERIFY(!note->isSeeking());
    QVERIFY(!view->hasTextToBeCopied());
    QCOMPARE(view->verticalScrollBar()->value(), scrolled);
    // The note did not play: it stands where the knob was let go.
    QVERIFY(qAbs(wave->played() - 0.75) <= 2 * onePixel);
    QVERIFY(!player.isPlaying(notePath));
    QCOMPARE(player.positionMs(notePath),
             Air::VoiceSeek::positionAt(wave->played(), wave->length()));

    // A drag across words selects them as before.
    const QPoint words = wordsPoint(QStringLiteral("Words of entry 4."));
    const QPoint further = words + QPoint(QApplication::startDragDistance() + 20, 0);
    QVERIFY(view->viewport()->rect().contains(words));
    sendMouse(QEvent::MouseButtonPress, words);
    sendMouse(QEvent::MouseMove, further);
    QVERIFY(view->hasTextToBeCopied());
    sendMouse(QEvent::MouseButtonRelease, further);
    QVERIFY(view->hasTextToBeCopied());
}

void TestChatVoiceKnob::aClickOnTheKnobIsNoClickOfTheTranscript()
{
    if (!core) {
        QSKIP("No home of the test's own or no AAC encoder, for a transcript with a voice note");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    const QPoint words = wordsPoint(QStringLiteral("Words of entry 4."));
    const QPoint knob = wavePoint(0.5);
    QVERIFY(view->viewport()->rect().contains(words));
    QVERIFY(view->viewport()->rect().contains(knob));

    // Three clicks on words select them (ChatWidget::handleMultiClickEvent).
    for (int i = 0; i < 3; ++i) {
        click(words);
    }
    QVERIFY(view->hasTextToBeCopied());
    QTest::qWait(QApplication::doubleClickInterval() + 100);

    // A click on the knob between clicks on words is none of theirs: no three of them add up.
    for (const QPoint& at : {words, words, knob, words, words}) {
        click(at);
        QVERIFY(!view->hasTextToBeCopied());
    }
    QVERIFY(!AirVoicePlayer::instance().isPlaying(notePath));
}

void TestChatVoiceKnob::overTheWaveThePointerSaysItMoves()
{
    if (!core) {
        QSKIP("No home of the test's own or no AAC encoder, for a transcript with a voice note");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    QTest::mouseMove(view->viewport(), wavePoint(0.5));
    QTRY_COMPARE(view->viewport()->cursor().shape(), Qt::PointingHandCursor);
}

int main(int argc, char* argv[])
{
    // The transcript needs a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // The transcript needs a Settings, which reads and writes the settings of the home folder: the
    // test gets a home of its own, which goes with it.
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    AirStyle::installFonts();
    TestChatVoiceKnob test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "chatvoiceknob_test.moc"
