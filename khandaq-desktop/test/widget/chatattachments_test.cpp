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

// KHANDAQ (parity MSG-14, 02.12.2026): Attachments over a conversation and its transcript. A voice
// message plays from one player, whichever of the two it was started in, and both show it; a file
// that comes while the panel is open stands on top of it, from the log the transcript shows.
#include "audio/iaudiocontrol.h"
#include "audio/iaudiosink.h"
#include "audio/iaudiosource.h"
#include "src/chatlog/chatline.h"
#include "src/chatlog/chatlinecontentproxy.h"
#include "src/chatlog/chatwidget.h"
#include "src/chatlog/content/filetransferwidget.h"
#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/core/toxfile.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/airalbum.h"
#include "src/model/air/airvoicedecoder.h"
#include "src/model/air/airvoiceencoder.h"
#include "src/model/friend.h"
#include "src/model/sessionchatlog.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/widget/air/airattachmentspanel.h"
#include "src/widget/air/airmediaparts.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"
#include "src/widget/translator.h"

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoresettings.h"

#include <QApplication>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QFileInfo>
#include <QHBoxLayout>
#include <QImage>
#include <QImageReader>
#include <QImageWriter>
#include <QLayout>
#include <QScrollBar>
#include <QSignalSpy>
#include <QStandardPaths>
#include <QTemporaryDir>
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

/** An output that takes the sound and plays none of it: the tests use no speaker. */
class SilentSink : public QObject, public IAudioSink
{
    Q_OBJECT
public:
    void playAudioBuffer(const int16_t*, int, unsigned, int) const override {}
    void playMono16Sound(const IAudioSink::Sound&, const QString&) override {}
    void startLoop() override {}
    void stopLoop() override {}
    operator bool() const override
    {
        return true;
    }

    SIGNAL_IMPL(SilentSink, finishedPlaying, void)
    SIGNAL_IMPL(SilentSink, invalidated, void)
};

class SilentAudio : public IAudioControl
{
public:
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
        return std::unique_ptr<IAudioSink>(new SilentSink);
    }
    std::unique_ptr<IAudioSink> makeCallSink() override
    {
        return std::unique_ptr<IAudioSink>(new SilentSink);
    }
    std::unique_ptr<IAudioSource> makeSource() override
    {
        return std::unique_ptr<IAudioSource>();
    }
};

Message textAt(const QString& content, qint64 timeMs)
{
    Message message;
    message.content = content;
    message.isAction = false;
    message.timestamp = QDateTime::fromMSecsSinceEpoch(timeMs);
    return message;
}

/** Puts the player back as the other tests find it: nothing plays, through no output. */
struct PlayerReset
{
    ~PlayerReset()
    {
        AirVoicePlayer::instance().stop();
        AirVoicePlayer::instance().setAudio(nullptr);
    }
};

/**
 * The rows of the tab of the panel in the order they stand, top to bottom; KHANDAQ (MED-29): the
 * marks of the days left out.
 */
QList<QWidget*> rowsOf(const AirAttachmentsPanel& panel)
{
    QList<QWidget*> rows;
    const auto* const holder = panel.findChild<QWidget*>(QStringLiteral("attachmentsRows"));
    for (int index = 0; holder && holder->layout() && index < holder->layout()->count(); ++index) {
        QWidget* const row = holder->layout()->itemAt(index)->widget();
        if (row && row->objectName() != QLatin1String("attachmentsDay")) {
            rows.append(row);
        }
    }
    return rows;
}

/** KHANDAQ (MED-29): whether a row offers "Show in folder": a file that is here. */
bool showsFolder(const QWidget* row)
{
    const auto* const folder = row->findChild<AirButton*>(QStringLiteral("attachmentFolder"));
    return folder && folder->isVisibleTo(row);
}

AirPlayButton* playOf(QWidget* holder)
{
    return holder ? holder->findChild<AirPlayButton*>(QStringLiteral("voiceListen")) : nullptr;
}

} // namespace

class TestChatAttachments : public QObject
{
    Q_OBJECT
public:
    explicit TestChatAttachments(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void cleanupTestCase();
    void cleanup();

    void aVoiceMessagePlaysFromOnePlayerInThePanelAndTheTranscript();
    void aFileThatComesWhileItIsOpenStandsOnTop();
    void theLineOfAFileOfAMemberSaysWhenItWasSent();
    void aFileWithoutANameSaysFileAndItsSize();
    void aHeicThatCameIsAPictureWhereQtReadsIt();
    void theGalleryFindsTheEntryAndTheCaptionOfAFile();

private:
    /** A chat with a person: words, their two voice messages, words; and its transcript. */
    void open();
    /** Waits until the view lays its lines out no more: it does so on a timer. */
    void settle();
    /** The entries of the files of the transcript, in its order. */
    QList<FileTransferWidget*> fileEntries() const;
    void receive(uint32_t number, const QString& path, ToxFile::FileStatus status);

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
    QString firstNote;
    QString secondNote;
    std::unique_ptr<SessionChatLog> log;
    std::unique_ptr<QWidget> host;
    ChatWidget* view = nullptr;
    AirAttachmentsPanel* panel = nullptr;
    const ToxPk person = keyOf(0x33);
};

void TestChatAttachments::initTestCase()
{
    // A Settings reads and writes the settings file of the Khandaq of this computer: it is made
    // only when that file lies in the home of the test.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/')) || !notes.isValid()) {
        return;
    }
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

    if (AirVoiceEncoder::canEncode()) {
        // Two notes as the phones write theirs: four seconds of a tone each.
        constexpr double pi = 3.14159265358979323846;
        std::vector<int16_t> samples(48000 * 4);
        for (size_t index = 0; index < samples.size(); ++index) {
            const double phase = 2.0 * pi * 440.0 * static_cast<double>(index) / 48000.0;
            samples[index] = static_cast<int16_t>(8000.0 * std::sin(phase));
        }
        firstNote = notes.filePath(QStringLiteral("voice_0a1b2c3d.file.m4a"));
        secondNote = notes.filePath(QStringLiteral("voice_4e5f6a7b.file.m4a"));
        QVERIFY(AirVoiceEncoder::encode(samples, 48000, firstNote));
        QVERIFY(AirVoiceEncoder::encode(samples, 48000, secondNote));
    }
}

void TestChatAttachments::cleanupTestCase()
{
    core.reset();
    documents.reset();
    smileys.reset();
    settings.reset();
}

void TestChatAttachments::cleanup()
{
    panel = nullptr;
    view = nullptr;
    host.reset();
    log.reset();
    AirVoicePlayer::instance().stop();
}

void TestChatAttachments::receive(uint32_t number, const QString& path, ToxFile::FileStatus status)
{
    ToxFile file(number, 0, QFileInfo(path).fileName(), path,
                 static_cast<uint64_t>(std::max<qint64>(1, QFileInfo(path).size())),
                 ToxFile::RECEIVING);
    file.resumeFileId = QByteArray(32, static_cast<char>('a' + number));
    file.status = ToxFile::INITIALIZING;
    log->onFileUpdated(person, file);
    if (status != ToxFile::INITIALIZING) {
        file.status = status;
        log->onFileUpdated(person, file);
    }
}

void TestChatAttachments::open()
{
    QVERIFY(core);
    log.reset(new SessionChatLog(*core, friendList, groupList));
    const qint64 start = QDateTime::currentMSecsSinceEpoch() - 3600000LL;
    log->onMessageReceived(person, textAt(QStringLiteral("Listen to these."), start));
    if (!firstNote.isEmpty()) {
        receive(1, firstNote, ToxFile::FINISHED);
        receive(2, secondNote, ToxFile::FINISHED);
    }
    log->onMessageReceived(person, textAt(QStringLiteral("The newest words."), start + 600000LL));

    host.reset(new QWidget());
    auto* const layout = new QHBoxLayout(host.get());
    layout->setContentsMargins(0, 0, 0, 0);
    view = new ChatWidget(*log, *core, *documents, *smileys, *settings, style, messages,
                          host.get(), ChatWidget::Kind::Person);
    layout->addWidget(view);
    // The panel over a column of its own, beside the transcript, as it stands over the dossier.
    auto* const column = new QWidget(host.get());
    column->setMinimumWidth(520);
    layout->addWidget(column);
    panel = new AirAttachmentsPanel(column);
    panel->follow(*log, false);
    host->resize(1100, 700);
    host->show();
    QVERIFY(QTest::qWaitForWindowExposed(host.get()));
    settle();
}

void TestChatAttachments::settle()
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

QList<FileTransferWidget*> TestChatAttachments::fileEntries() const
{
    QList<FileTransferWidget*> entries;
    for (const ChatLine::Ptr& line : view->spokenLines()) {
        // A file stands in the second part of its entry, under its author (renderFile).
        const auto* const proxy =
            line ? qobject_cast<ChatLineContentProxy*>(line->getContent(1)) : nullptr;
        if (auto* const entry =
                proxy ? qobject_cast<FileTransferWidget*>(proxy->getWidget()) : nullptr) {
            entries.append(entry);
        }
    }
    return entries;
}

/**
 * The player is one: a voice message started in the panel shows as playing in the transcript too,
 * and one started in the transcript stops the one of the panel, which shows it; a pause in either
 * shows in both.
 */
void TestChatAttachments::aVoiceMessagePlaysFromOnePlayerInThePanelAndTheTranscript()
{
    if (!core || firstNote.isEmpty() || !AirVoiceDecoder::canDecode()) {
        QSKIP("No home of the test's own or no AAC encoder and decoder, for voice messages");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    SilentAudio audio;
    PlayerReset reset;
    AirVoicePlayer& player = AirVoicePlayer::instance();
    player.setAudio(&audio);

    panel->openOnMedia();
    panel->showTab(Air::ChatGallery::Tab::Voice);
    const QList<QWidget*> rows = rowsOf(*panel);
    QCOMPARE(rows.size(), 2);
    // The newest first: the second note, then the first.
    AirPlayButton* const panelSecond = playOf(rows.at(0));
    AirPlayButton* const panelFirst = playOf(rows.at(1));
    const QList<FileTransferWidget*> entries = fileEntries();
    QCOMPARE(entries.size(), 2);
    AirPlayButton* const transcriptFirst = playOf(entries.at(0));
    AirPlayButton* const transcriptSecond = playOf(entries.at(1));
    QVERIFY(panelFirst && panelSecond && transcriptFirst && transcriptSecond);
    QTRY_VERIFY(panelFirst->isEnabled() && panelSecond->isEnabled());

    // Started in the panel: both show it.
    panelFirst->click();
    QTRY_VERIFY(player.isPlaying(firstNote));
    QTRY_VERIFY(panelFirst->isPlaying() && transcriptFirst->isPlaying());
    QVERIFY(!panelSecond->isPlaying() && !transcriptSecond->isPlaying());

    // Another started in the transcript: the first stops in both.
    transcriptSecond->click();
    QTRY_VERIFY(player.isPlaying(secondNote));
    QVERIFY(!player.isPlaying(firstNote));
    QTRY_VERIFY(!panelFirst->isPlaying() && !transcriptFirst->isPlaying());
    QTRY_VERIFY(panelSecond->isPlaying() && transcriptSecond->isPlaying());

    // Paused in the panel once it played a little: so it shows in the transcript.
    QTRY_VERIFY(player.positionMs(secondNote) > 0);
    panelSecond->click();
    QVERIFY(!player.isPlaying(secondNote));
    QTRY_VERIFY(!panelSecond->isPlaying() && !transcriptSecond->isPlaying());
    QVERIFY(player.positionMs(secondNote) > 0);
}

/**
 * A file that comes while the panel is open stands on top of Files once the log tells of it,
 * without the panel opening again; it opens once it came whole, and goes once it is deleted.
 */
void TestChatAttachments::aFileThatComesWhileItIsOpenStandsOnTop()
{
    if (!core) {
        QSKIP("No home of the test's own, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    const QString plan = notes.filePath(QStringLiteral("plan.pdf"));
    QFile planFile(plan);
    QVERIFY(planFile.open(QIODevice::WriteOnly));
    QCOMPARE(planFile.write("%PDF-1.4\n"), qint64(9));
    planFile.close();
    receive(3, plan, ToxFile::FINISHED);

    panel->openOnMedia();
    panel->showTab(Air::ChatGallery::Tab::Files);
    QSignalSpy folds(panel, &AirFoldPanel::openChanged);
    QCOMPARE(rowsOf(*panel).size(), 1);

    const QString arrived = notes.filePath(QStringLiteral("arrived.pdf"));
    QFile arrivedFile(arrived);
    QVERIFY(arrivedFile.open(QIODevice::WriteOnly));
    QCOMPARE(arrivedFile.write("%PDF-1.4\n"), qint64(9));
    arrivedFile.close();
    // It is coming: not here yet.
    receive(4, arrived, ToxFile::INITIALIZING);
    QTRY_COMPARE(rowsOf(*panel).size(), 2);
    QWidget* const top = rowsOf(*panel).at(0);
    QVERIFY(top->accessibleName().startsWith(QStringLiteral("⁨arrived.pdf⁩, ")));
    QVERIFY(!showsFolder(top));
    QCOMPARE(folds.count(), 0);
    QVERIFY(panel->isOpen());

    // It came whole: it opens.
    ToxFile file(4, 0, QStringLiteral("arrived.pdf"), arrived, 9, ToxFile::RECEIVING);
    file.resumeFileId = QByteArray(32, static_cast<char>('a' + 4));
    file.status = ToxFile::FINISHED;
    log->onFileUpdated(person, file);
    QTRY_VERIFY(rowsOf(*panel).size() == 2 && showsFolder(rowsOf(*panel).at(0))
                && rowsOf(*panel).at(0)->accessibleName().startsWith(
                    QStringLiteral("⁨arrived.pdf⁩, ")));
    QSignalSpy opens(panel, &AirAttachmentsPanel::fileOpenRequested);
    qobject_cast<QAbstractButton*>(rowsOf(*panel).at(0))->click();
    QCOMPARE(opens.count(), 1);
    QCOMPARE(opens.at(0).at(0).toString(), arrived);
    QCOMPARE(folds.count(), 0);

    // Deleted for me: it goes from the list as from the transcript.
    size_t arrivedIndex = log->getNextIdx().get();
    for (size_t index = log->getFirstIdx().get(); index < log->getNextIdx().get(); ++index) {
        const ChatLogItem& item = log->at(ChatLogIdx(index));
        if (item.getContentType() == ChatLogItem::ContentType::fileTransfer
            && item.getContentAsFile().file.fileName == QStringLiteral("arrived.pdf")) {
            arrivedIndex = index;
        }
    }
    QVERIFY(arrivedIndex < log->getNextIdx().get());
    log->hideItem(ChatLogIdx(arrivedIndex));
    QTRY_COMPARE(rowsOf(*panel).size(), 1);
    QVERIFY(rowsOf(*panel).at(0)->accessibleName().startsWith(QStringLiteral("⁨plan.pdf⁩, ")));
    QCOMPARE(folds.count(), 0);
}

/**
 * KHANDAQ (12.12.2026, NAMES.md §8, MED-27): a file without a name, an empty one or only an
 * extension, shows the word File and its size on its entry, and a screen reader hears the same; the
 * entry showed an empty name and said ", 9 B". One with a name keeps it.
 */
/**
 * KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): the line of a file of a member of a group says
 * when its packet says it was sent, as its bubble does, and stands where it came: on top, as the
 * newest that came.
 */
void TestChatAttachments::theLineOfAFileOfAMemberSaysWhenItWasSent()
{
    if (!core) {
        QSKIP("No home of the test's own, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    panel->openOnMedia();
    panel->showTab(Air::ChatGallery::Tab::Files);
    const qsizetype before = rowsOf(*panel).size();
    const QString lesson = notes.filePath(QStringLiteral("lesson.pdf"));
    QFile lessonFile(lesson);
    QVERIFY(lessonFile.open(QIODevice::WriteOnly));
    QCOMPARE(lessonFile.write("%PDF-1.4\n"), qint64(9));
    lessonFile.close();
    const QDateTime sent = QDateTime::currentDateTime().addSecs(-71 * 60);
    ToxFile file(31, 0, QStringLiteral("lesson.pdf"), lesson, 9, ToxFile::RECEIVING);
    file.resumeFileId = QByteArray(32, '\x51');
    file.status = ToxFile::INITIALIZING;
    file.sentTime = sent;
    log->onFileUpdated(person, file);
    QTRY_COMPARE(rowsOf(*panel).size(), before + 1);
    const QString spoken = rowsOf(*panel).at(0)->accessibleName();
    QVERIFY2(spoken.startsWith(QStringLiteral("\u2068lesson.pdf\u2069, ")), qPrintable(spoken));
    const QString said = AirStrings::messageTimeText(sent.time(), Translator::locale());
    const QString came = AirStrings::messageTimeText(QTime::currentTime(), Translator::locale());
    QVERIFY2(spoken.contains(said), qPrintable(spoken + QStringLiteral(" / ") + said));
    QVERIFY2(said == came || !spoken.contains(came), qPrintable(spoken));
}

void TestChatAttachments::aFileWithoutANameSaysFileAndItsSize()
{
    if (!core) {
        QSKIP("No home of the test's own, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    const qsizetype before = fileEntries().size();
    const QStringList names{QString(), QStringLiteral(".pdf"), QStringLiteral(" . .docx"),
                            QStringLiteral(".tar.gz")};
    uint32_t number = 20;
    for (const QString& name : names) {
        const QString path = notes.filePath(QStringLiteral("nameless_%1.bin").arg(number));
        QFile bytes(path);
        QVERIFY(bytes.open(QIODevice::WriteOnly));
        QCOMPARE(bytes.write("123456789"), qint64(9));
        bytes.close();
        ToxFile file(number, 0, name, path, 9, ToxFile::RECEIVING);
        file.resumeFileId = QByteArray(32, static_cast<char>('a' + number % 26));
        file.status = ToxFile::INITIALIZING;
        log->onFileUpdated(person, file);
        ++number;
    }
    settle();
    QTRY_COMPARE(fileEntries().size(), before + names.size());
    const QList<FileTransferWidget*> entries = fileEntries();
    for (qsizetype i = 0; i < names.size(); ++i) {
        const QString spoken = entries.at(before + i)->accessibleName();
        const QString shown = names.at(i) == QStringLiteral(".tar.gz") ? names.at(i)
                                                                         : QStringLiteral("File");
        QVERIFY2(spoken.startsWith(shown + QStringLiteral(", ")),
                 qPrintable(names.at(i) + QStringLiteral(" -> ") + spoken));
    }
}

/**
 * KHANDAQ (12.12.2026, docs/LARGE-FILES.md 11.1): a HEIC photo that came stood as the line of a
 * file on a Mac, whose Qt reads it, while the phones showed it. Where Qt reads HEIC its entry is
 * its picture; a photo Qt does not read here (an AVIF on a Qt with no plugin for it) stays the
 * line of a file with its name.
 */
void TestChatAttachments::aHeicThatCameIsAPictureWhereQtReadsIt()
{
    if (!core) {
        QSKIP("No home of the test's own, for a transcript");
    }
    if (!QImageWriter::supportedImageFormats().contains(QByteArrayLiteral("heic"))) {
        QSKIP("No HEIC writer here to make the photo of the test");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    const qsizetype before = fileEntries().size();
    const QString heic = notes.filePath(QStringLiteral("photo_9b0a4ceb.heic"));
    QImage picture(64, 48, QImage::Format_RGB32);
    picture.fill(QColor(46, 125, 50));
    QImageWriter writer(heic, QByteArrayLiteral("heic"));
    QVERIFY2(writer.write(picture), qPrintable(writer.errorString()));
    receive(30, heic, ToxFile::FINISHED);
    const QString avif = notes.filePath(QStringLiteral("photo_7f3a91c0.avif"));
    QFile bytes(avif);
    QVERIFY(bytes.open(QIODevice::WriteOnly));
    QCOMPARE(bytes.write(QByteArray("\0\0\0\x1c" "ftypavif", 12)), qint64(12));
    bytes.close();
    receive(31, avif, ToxFile::FINISHED);
    settle();
    QTRY_COMPARE(fileEntries().size(), before + 2);
    const QList<FileTransferWidget*> entries = fileEntries();
    QWidget* const heicPicture =
        entries.at(before)->findChild<QWidget*>(QStringLiteral("filePreview"));
    QVERIFY(heicPicture);
    QTRY_VERIFY2(!heicPicture->isHidden(), qPrintable(entries.at(before)->accessibleName()));
    QWidget* const avifPicture =
        entries.at(before + 1)->findChild<QWidget*>(QStringLiteral("filePreview"));
    QVERIFY(avifPicture);
    if (!QImageReader::supportedImageFormats().contains(QByteArrayLiteral("avif"))) {
        QVERIFY(avifPicture->isHidden());
        const QString spoken = entries.at(before + 1)->accessibleName();
        QVERIFY2(spoken.startsWith(QStringLiteral("photo_7f3a91c0.avif, ")), qPrintable(spoken));
    }
}

/**
 * KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 6 items 1 and 7): the gallery reads the caption of
 * an album as the log does, by the id and the time of an item; Show in chat finds the entry of a
 * file by its id and its direction near its time, and nothing for a file the log does not hold.
 */
void TestChatAttachments::theGalleryFindsTheEntryAndTheCaptionOfAFile()
{
    if (!core) {
        QSKIP("No home of the test's own, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    Air::Album::Tag shape;
    shape.albumId = QByteArray::fromHex("0102030405060708");
    shape.count = 2;
    shape.hasCaption = true;
    QVector<QByteArray> ids;
    for (int index = 0; index < shape.count; ++index) {
        Air::Album::Tag item = shape;
        item.index = index;
        ids.append(Air::Album::makeTag(item, QByteArray(16, '\x7f')));
        const QString path = notes.filePath(QStringLiteral("album_%1.jpg").arg(index));
        QFile bytes(path);
        QVERIFY(bytes.open(QIODevice::WriteOnly));
        QCOMPARE(bytes.write("123456789"), qint64(9));
        bytes.close();
        ToxFile file(static_cast<uint32_t>(40 + index), 0, QFileInfo(path).fileName(), path, 9,
                     ToxFile::RECEIVING);
        file.resumeFileId = ids.last();
        file.status = ToxFile::INITIALIZING;
        log->onFileUpdated(person, file);
        file.status = ToxFile::FINISHED;
        log->onFileUpdated(person, file);
    }
    Air::Album::Tag words = shape;
    words.index = -1;
    Message caption =
        textAt(QStringLiteral("Words under the album"), QDateTime::currentMSecsSinceEpoch());
    caption.wireId = Air::Album::makeTag(words, QByteArray(16, '\x3c'));
    log->onMessageReceived(person, caption);
    settle();

    // The time of the second item, as its row in the gallery has it.
    qint64 timeMs = -1;
    for (size_t index = log->getFirstIdx().get(); index < log->getNextIdx().get(); ++index) {
        const ChatLogItem& item = log->at(ChatLogIdx(index));
        if (item.getContentType() == ChatLogItem::ContentType::fileTransfer
            && item.getContentAsFile().file.resumeFileId == ids.at(1)) {
            timeMs = item.getTimestamp().toMSecsSinceEpoch();
        }
    }
    QVERIFY(timeMs > 0);
    const QString said = view->albumCaptionOf(ids.at(1), timeMs);
    QVERIFY2(said.contains(QStringLiteral("Words under the album")), qPrintable(said));
    QCOMPARE(view->albumCaptionOf(QByteArray(32, '\x01'), timeMs), QString());

    QVERIFY(view->showFileEntry(ids.at(1), false, timeMs));
    // Not as ours, not by an id the log does not hold, not far from its time.
    QVERIFY(!view->showFileEntry(ids.at(1), true, timeMs));
    QVERIFY(!view->showFileEntry(QByteArray(32, '\x01'), false, timeMs));
    QVERIFY(!view->showFileEntry(ids.at(1), false, timeMs + 10 * 60 * 1000));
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
    TestChatAttachments test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "chatattachments_test.moc"
