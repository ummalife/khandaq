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

// KHANDAQ (MED-25, docs/MEDIA-METADATA.md): the photos and videos the desktop sends, on the form's own paths: the
// dialog before files go hands its send clean copies named by the contract and every other file as it is; its Send as
// files hands the files as they were chosen; what cannot be cleaned is said and offered as a file; a pasted picture
// goes clean; the viewer draws a photo upright by its orientation. The photos are the vectors' camera files.

#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/airmediaclean.h"
#include "src/model/air/airvideomessage.h"
#include "src/model/group.h"
#include "src/model/groupmessagedispatcher.h"
#include "src/model/message.h"
#include "src/model/notes.h"
#include "src/model/sessionchatlog.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/form/groupchatform.h"
#include "src/widget/style.h"
#include "src/widget/tool/imageviewerwidget.h"
#include "src/widget/tool/imessageboxmanager.h"
#include "src/widget/translator.h"

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoresettings.h"

#include <QAbstractButton>
#include <QApplication>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QBuffer>
#include <QLabel>
#include <QPainter>
#include <QPointer>
#include <QRegularExpression>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <tox/tox.h>

#include <memory>

#ifndef KHANDAQ_MEDIA_METADATA_VECTORS
#error "KHANDAQ_MEDIA_METADATA_VECTORS names tools/media-metadata/media_metadata_vectors.json (cmake/Testing.cmake)"
#endif

namespace MC = Air::MediaClean;
using AirText = AirStrings::Text;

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
    bool askQuestion(const QString&, const QString&, const QString&, const QString&, bool defaultAns, bool) override
    {
        return defaultAns;
    }
    void confirmExecutableOpen(const QFileInfo&) override {}
};

/** A group's form that records what goes to the core instead of sending it. */
class RecordingForm : public GroupChatForm
{
public:
    using GroupChatForm::GroupChatForm;

    void offer(const QStringList& paths)
    {
        offerFiles(paths);
    }
    void paste(const QPixmap& picture)
    {
        previewImage(picture);
        sendComposed();
    }
    QString copiesFolder() const
    {
        return sentMediaFolder();
    }

    /** Each send: the files in their order, and whether they went as an album. */
    QVector<QStringList> sends;
    QVector<bool> albums;
    QStringList captions;

protected:
    void sendPreparedFiles(const QStringList& paths) override
    {
        sends.append(paths);
        albums.append(false);
        captions.append(QString());
    }
    void sendPreparedAlbum(const QStringList& paths, const QString& caption, bool asAlbum) override
    {
        sends.append(paths);
        albums.append(asAlbum);
        captions.append(caption);
    }
};

/** KHANDAQ (27.12.2026): a group's form that hands its core what it sends, each way it sends. */
class SendingForm : public GroupChatForm
{
public:
    using GroupChatForm::GroupChatForm;

    void send(int way, const QStringList& paths)
    {
        switch (way) {
        case 0:
        case 1:
            sendPreparedFiles(paths);
            break;
        case 2:
            sendPreparedAlbum(paths, QString(), true);
            break;
        case 3:
            sendForwardedWithLine(paths, QStringLiteral("Look"), false);
            break;
        default:
            sendCircle(paths.first(), Air::VideoMessage::writeTag(1000, 480, QByteArray(20, 'c')));
            break;
        }
    }
};

QJsonObject vectors()
{
    static const QJsonObject read = [] {
        QFile file(QStringLiteral(KHANDAQ_MEDIA_METADATA_VECTORS));
        return file.open(QIODevice::ReadOnly) ? QJsonDocument::fromJson(file.readAll()).object() : QJsonObject();
    }();
    return read;
}

/** The input and the expected output of the case of a section whose words start with what. */
QPair<QByteArray, QByteArray> vectorCase(const QString& section, const QString& what)
{
    for (const QJsonValue& value : vectors().value(section).toArray()) {
        const QJsonObject kase = value.toObject();
        if (kase.value(QStringLiteral("what")).toString().startsWith(what)) {
            return qMakePair(QByteArray::fromHex(kase.value(QStringLiteral("inHex")).toString().toLatin1()),
                             QByteArray::fromHex(kase.value(QStringLiteral("expectHex")).toString().toLatin1()));
        }
    }
    return {};
}

QByteArray readFile(const QString& path)
{
    QFile file(path);
    return file.open(QIODevice::ReadOnly) ? file.readAll() : QByteArray();
}

bool writeFile(const QString& path, const QByteArray& bytes)
{
    QFile file(path);
    return file.open(QIODevice::WriteOnly) && file.write(bytes) == bytes.size();
}

AirDialog* dialogIn(QWidget* window)
{
    for (AirDialog* const dialog : window->findChildren<AirDialog*>()) {
        if (dialog->isVisible()) {
            return dialog;
        }
    }
    return nullptr;
}

/** The dialog up over window that has a button of those words. */
AirDialog* dialogWith(QWidget* window, const QString& text);

/** The button of a dialog whose words are text. */
QAbstractButton* buttonOf(AirDialog* dialog, const QString& text)
{
    for (QAbstractButton* const button : dialog->findChildren<QAbstractButton*>()) {
        if (button->isVisible() && button->text() == text) {
            return button;
        }
    }
    return nullptr;
}

AirDialog* dialogWith(QWidget* window, const QString& text)
{
    for (AirDialog* const dialog : window->findChildren<AirDialog*>()) {
        if (dialog->isVisible() && buttonOf(dialog, text)) {
            return dialog;
        }
    }
    return nullptr;
}

QString wordsOf(AirDialog* dialog)
{
    QStringList words;
    for (QLabel* const label : dialog->findChildren<QLabel*>()) {
        words.append(label->text());
    }
    return words.join(QLatin1Char('\n'));
}

void click(QAbstractButton* button)
{
    QTest::mouseClick(button, Qt::LeftButton, Qt::NoModifier, button->rect().center());
}

/** The words of Send as files for count files, as the dialog shows them. */
QString asFiles(int count)
{
    return AirStrings::text(count == 1 ? AirText::MediaSendAsFile : AirText::FilesSendAsFiles);
}

/** The words of the vectors' camera that say who, where and when. */
bool saysWhoWhereWhen(const QByteArray& bytes)
{
    for (const char* word : {"Khandaq Phone Co", "KQ-7 Pro", "2026:12:01", "SN-20261201-0042", "41,0.492N",
                             "harbour", "com.apple.quicktime.location", "+41.0082+028.9784"}) {
        if (bytes.contains(word)) {
            return true;
        }
    }
    return false;
}

} // namespace

class TestMediaSend : public QObject
{
    Q_OBJECT
public:
    explicit TestMediaSend(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void init();
    void cleanup();
    void cleanupTestCase();

    void sendGivesThePhotoCleanAndTheDocumentAsItIs();
    void sendAsFilesGivesTheFilesAsChosen();
    void aDocumentAloneGoesAtOnceWithoutTheChoice();
    void anAlbumGoesCleanInItsOrder();
    void whatCannotBeCleanedIsOfferedAsAFile();
    void aPastedPictureGoesClean();
    void theViewerDrawsAPhotoUpright();
    void aFileOfOursGoesAfterTheTextBeforeIt_data();
    void aFileOfOursGoesAfterTheTextBeforeIt();
    void mediaSendShots();

private:
    void setupForm();
    QString file(const QString& name, const QByteArray& bytes);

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
    std::unique_ptr<RecordingForm> form;
    std::unique_ptr<QTemporaryDir> files;
    QByteArray camera;
    QByteArray cameraClean;
};

void TestMediaSend::initTestCase()
{
    QVERIFY2(!vectors().isEmpty(), KHANDAQ_MEDIA_METADATA_VECTORS);
    const QPair<QByteArray, QByteArray> photo = vectorCase(QStringLiteral("jpeg"), QStringLiteral("a phone's camera"));
    camera = photo.first;
    cameraClean = photo.second;
    QVERIFY(saysWhoWhereWhen(camera));
    QVERIFY(!saysWhoWhereWhen(cameraClean));
    // A Settings reads and writes the settings file of the Khandaq of this computer: it is made only when that file
    // lies in the home of the test.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        QSKIP("The settings would not stay in the test's home");
    }
    settings.reset(new Settings(messages));
    smileys.reset(new SmileyPack(*settings));
    documents.reset(new DocumentCache(*smileys, *settings));
    AirStyle::instance().follow(*settings, style, nullptr);
    // The English plural forms of the app (translations/en.ts), as the app loads them.
    Translator::translate(QStringLiteral("en"));
    // A core that is never started or told of a node: it stays off every network.
    core = Core::makeToxCore({}, coreSettings, noNodes);
    if (core) {
        groupNumber = core->createGroup(QStringLiteral("Photos"), TOX_GROUP_PRIVACY_STATE_PRIVATE);
    }
}

void TestMediaSend::init()
{
    files.reset(new QTemporaryDir());
    QVERIFY(files->isValid());
    setupForm();
}

void TestMediaSend::cleanup()
{
    if (form) {
        // The copies of this test go with it.
        QDir(form->copiesFolder()).removeRecursively();
    }
    form.reset();
    log.reset();
    dispatcher.reset();
    group.reset();
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
    files.reset();
}

void TestMediaSend::cleanupTestCase()
{
    core.reset();
    documents.reset();
    smileys.reset();
    settings.reset();
}

void TestMediaSend::setupForm()
{
    if (!core || groupNumber < 0) {
        QSKIP("No core for the group");
    }
    group.reset(new Group(groupNumber, core->getGroupPersistentId(static_cast<uint32_t>(groupNumber)),
                          QStringLiteral("Photos"), false, QStringLiteral("Me"), *core, *core, friendList));
    dispatcher.reset(new NotesDispatcher(nullptr));
    log.reset(new SessionChatLog(*core, friendList, groupList));
    form.reset(new RecordingForm(*core, group.get(), *log, *dispatcher, *settings, *documents, *smileys, style,
                                 messages, friendList, groupList));
    form->resize(900, 640);
    form->setVisible(true);
    QVERIFY(QTest::qWaitForWindowExposed(form.get()));
}

QString TestMediaSend::file(const QString& name, const QByteArray& bytes)
{
    const QString path = files->filePath(name);
    return writeFile(path, bytes) ? path : QString();
}

/**
 * Send hands over a copy of the photo in the folder of copies, named photo_ and eight hex digits, that is the vectors'
 * cleaned photo byte for byte; the document goes as it is, in its place; the photo chosen stays as it was.
 */
void TestMediaSend::sendGivesThePhotoCleanAndTheDocumentAsItIs()
{
    QCOMPARE(asFiles(1), QStringLiteral("Send as a file"));
    QCOMPARE(asFiles(2), QStringLiteral("Send as files"));
    const QString photo = file(QStringLiteral("IMG_20261201_091530.jpg"), camera);
    const QString plan = file(QStringLiteral("plan.pdf"), QByteArray("%PDF-1.4 plan"));
    form->offer({photo, plan});
    AirDialog* const dialog = dialogIn(form.get());
    QVERIFY(dialog);
    QAbstractButton* const send = buttonOf(dialog, AirStrings::text(AirText::ComposeSend));
    QVERIFY(send);
    QVERIFY(buttonOf(dialog, asFiles(2)));
    click(send);
    QTRY_COMPARE(form->sends.size(), 1);
    const QStringList sent = form->sends.first();
    QCOMPARE(sent.size(), 2);
    QCOMPARE(QFileInfo(sent.at(0)).absolutePath(), QDir(form->copiesFolder()).absolutePath());
    QVERIFY2(QRegularExpression(QStringLiteral("^photo_[0-9a-f]{8}\\.jpg$"))
                 .match(QFileInfo(sent.at(0)).fileName())
                 .hasMatch(),
             qPrintable(sent.at(0)));
    QCOMPARE(readFile(sent.at(0)), cameraClean);
    QCOMPARE(MC::orientationOf(readFile(sent.at(0))), 6);
    QCOMPARE(sent.at(1), plan);
    QCOMPARE(readFile(photo), camera);
    QVERIFY(!form->albums.first());
}

/** Send as files hands over the files as they were chosen, with what the camera wrote. */
void TestMediaSend::sendAsFilesGivesTheFilesAsChosen()
{
    const QString photo = file(QStringLiteral("IMG_20261201_091530.jpg"), camera);
    const QString plan = file(QStringLiteral("plan.pdf"), QByteArray("%PDF-1.4 plan"));
    form->offer({photo, plan});
    AirDialog* const dialog = dialogIn(form.get());
    QVERIFY(dialog);
    QAbstractButton* const choice = buttonOf(dialog, asFiles(2));
    QVERIFY(choice);
    click(choice);
    QCOMPARE(form->sends.size(), 1);
    QCOMPARE(form->sends.first(), (QStringList{photo, plan}));
    QVERIFY(saysWhoWhereWhen(readFile(form->sends.first().first())));
    QVERIFY(!QDir(form->copiesFolder()).exists() || QDir(form->copiesFolder()).isEmpty());
    // One photo alone: the words of one.
    form->offer({photo});
    QTRY_VERIFY(dialogWith(form.get(), asFiles(1)));
    dialogWith(form.get(), asFiles(1))->cancel();
}

/** Without a photo or a video there is nothing to choose, and Send hands the files over at once. */
void TestMediaSend::aDocumentAloneGoesAtOnceWithoutTheChoice()
{
    const QString plan = file(QStringLiteral("plan.pdf"), QByteArray("%PDF-1.4 plan"));
    // A JPEG named as a document is a document: the person chose a file.
    const QString scan = file(QStringLiteral("scan.dat"), camera);
    form->offer({plan, scan});
    AirDialog* const dialog = dialogIn(form.get());
    QVERIFY(dialog);
    QVERIFY(!buttonOf(dialog, asFiles(2)));
    click(buttonOf(dialog, AirStrings::text(AirText::ComposeSend)));
    QCOMPARE(form->sends.size(), 1);
    QCOMPARE(form->sends.first(), (QStringList{plan, scan}));
}

/** An album's photos and videos go as their clean copies, in their order, as one album. */
void TestMediaSend::anAlbumGoesCleanInItsOrder()
{
    const QPair<QByteArray, QByteArray> video = vectorCase(QStringLiteral("bmff"), QStringLiteral("an MP4 from a phone"));
    const QPair<QByteArray, QByteArray> screen = vectorCase(QStringLiteral("png"), QStringLiteral("a screenshot"));
    QVERIFY(!video.first.isEmpty() && !screen.first.isEmpty());
    QVERIFY(saysWhoWhereWhen(video.first));
    const QStringList chosen = {file(QStringLiteral("IMG_20261201_091530.jpg"), camera),
                                // A QuickTime file by its brand, as a phone writes it, named .mp4: it leaves as .mov.
                                file(QStringLiteral("VID_20261201_091600.mp4"), video.first),
                                file(QStringLiteral("Screenshot 2026-12-01 at 09.17.00.png"), screen.first)};
    form->offer(chosen);
    AirDialog* const dialog = dialogIn(form.get());
    QVERIFY(dialog);
    QVERIFY(buttonOf(dialog, asFiles(2)));
    click(buttonOf(dialog, AirStrings::text(AirText::ComposeSend)));
    QTRY_COMPARE(form->sends.size(), 1);
    const QStringList sent = form->sends.first();
    QCOMPARE(sent.size(), 3);
    QVERIFY(form->albums.first());
    QVERIFY2(QRegularExpression(QStringLiteral("^video_[0-9a-f]{8}\\.mov$"))
                 .match(QFileInfo(sent.at(1)).fileName())
                 .hasMatch(),
             qPrintable(sent.at(1)));
    QVERIFY(QFileInfo(sent.at(2)).fileName().startsWith(QStringLiteral("photo_")));
    QCOMPARE(readFile(sent.at(0)), cameraClean);
    QCOMPARE(readFile(sent.at(1)), video.second);
    QCOMPARE(readFile(sent.at(2)), screen.second);
    for (const QString& path : sent) {
        QVERIFY2(!saysWhoWhereWhen(readFile(path)), qPrintable(path));
    }
    for (const QString& path : chosen) {
        QVERIFY(!sent.contains(path));
    }
}

/**
 * A photo that cannot be cleaned is not sent as one: the others go, and a dialog says why and offers it as a file,
 * which goes as it is.
 */
void TestMediaSend::whatCannotBeCleanedIsOfferedAsAFile()
{
    const QString broken = file(QStringLiteral("broken.jpg"), QByteArray("not a picture at all"));
    const QString photo = file(QStringLiteral("IMG_20261201_091530.jpg"), camera);
    const QString plan = file(QStringLiteral("plan.pdf"), QByteArray("%PDF-1.4 plan"));
    form->offer({broken, photo, plan});
    AirDialog* const dialog = dialogIn(form.get());
    QVERIFY(dialog);
    click(buttonOf(dialog, AirStrings::text(AirText::ComposeSend)));
    QTRY_COMPARE(form->sends.size(), 1);
    QCOMPARE(form->sends.first().size(), 2);
    QCOMPARE(readFile(form->sends.first().at(0)), cameraClean);
    QCOMPARE(form->sends.first().at(1), plan);
    QTRY_VERIFY(dialogWith(form.get(), asFiles(1)));
    AirDialog* const offer = dialogWith(form.get(), asFiles(1));
    const QString words = wordsOf(offer);
    QVERIFY2(words.contains(AirStrings::text(AirText::FileNotSentTitle)), qPrintable(words));
    QVERIFY2(words.contains(QStringLiteral("couldn't be cleaned of its location, device and dates")),
             qPrintable(words));
    QVERIFY2(words.contains(QStringLiteral("broken.jpg")), qPrintable(words));
    QAbstractButton* const asFile = buttonOf(offer, asFiles(1));
    QVERIFY(asFile);
    click(asFile);
    QCOMPARE(form->sends.size(), 2);
    QCOMPARE(form->sends.at(1), QStringList{broken});
}

/** A pasted picture goes as a clean PNG named photo_ and eight hex digits: no text Qt would write again. */
void TestMediaSend::aPastedPictureGoesClean()
{
    QImage picture(40, 30, QImage::Format_RGB32);
    picture.fill(qRgb(10, 140, 90));
    form->paste(QPixmap::fromImage(picture));
    QCOMPARE(form->sends.size(), 1);
    const QString sent = form->sends.first().first();
    QVERIFY2(QRegularExpression(QStringLiteral("^photo_[0-9a-f]{8}\\.png$")).match(QFileInfo(sent).fileName()).hasMatch(),
             qPrintable(sent));
    const QByteArray bytes = readFile(sent);
    QCOMPARE(MC::kindOf(bytes), MC::Kind::Png);
    QVERIFY(MC::isClean(bytes));
    QImage again;
    QVERIFY(again.loadFromData(bytes));
    QCOMPARE(again.size(), QSize(40, 30));
    QFile::remove(sent);
}

/** The viewer draws a photo with orientation 6 upright, as the bubble does: the 16 x 8 picture stands 8 x 16. */
void TestMediaSend::theViewerDrawsAPhotoUpright()
{
    const QString photo = file(QStringLiteral("turned.jpg"), cameraClean);
    QCOMPARE(MC::orientationOf(cameraClean), 6);
    auto* const viewer = new ImageViewerWidget(photo);
    QVERIFY(QTest::qWaitForWindowExposed(viewer));
    const auto drawn = [viewer] {
        for (QLabel* const label : viewer->findChildren<QLabel*>()) {
#if QT_VERSION >= QT_VERSION_CHECK(5, 15, 0)
            const QPixmap picture = label->pixmap(Qt::ReturnByValue);
#else
            const QPixmap picture = label->pixmap() ? *label->pixmap() : QPixmap();
#endif
            if (!picture.isNull()) {
                return picture;
            }
        }
        return QPixmap();
    };
    QTRY_VERIFY(!drawn().isNull());
    const QPixmap shown = drawn();
    QVERIFY2(shown.height() > shown.width(),
             qPrintable(QStringLiteral("%1 x %2").arg(shown.width()).arg(shown.height())));
    viewer->close();
}

void TestMediaSend::aFileOfOursGoesAfterTheTextBeforeIt_data()
{
    QTest::addColumn<int>("way");
    QTest::addColumn<QStringList>("names");
    QTest::addColumn<int>("size");
    const QStringList album{QStringLiteral("one.jpg"), QStringLiteral("two.jpg")};
    QTest::newRow("a file of one packet") << 0 << QStringList{QStringLiteral("notes.pdf")} << 1234;
    QTest::newRow("a file of more packets") << 1 << QStringList{QStringLiteral("book.pdf")}
                                            << 200000;
    QTest::newRow("an album") << 2 << album << 1234;
    QTest::newRow("a forwarded file") << 3 << QStringList{QStringLiteral("seen.pdf")} << 1234;
    QTest::newRow("a circle") << 4 << QStringList{QStringLiteral("circle.mp4")} << 1234;
}

/**
 * KHANDAQ (27.12.2026): a file of ours sent right after a text of ours goes after it, each way the
 * form sends one, and an item of an album after the one before it: the time its packets say, which
 * its entry stands at (Core::groupFileSendStarted, GRP-24), is the next stamp of the chat, as the
 * text's is, not the clock the stamps run ahead of.
 */
void TestMediaSend::aFileOfOursGoesAfterTheTextBeforeIt()
{
    QFETCH(int, way);
    QFETCH(QStringList, names);
    QFETCH(int, size);
    const MessageProcessor::SharedParams params(tox_max_message_length(), 10 * 1024 * 1024);
    MessageProcessor processor(params);
    // Stamps run ahead of the clock after entries made within one millisecond; ten minutes ahead
    // here, so that no pause of the computer brings the clock past them.
    processor.setClock([] { return QDateTime::currentMSecsSinceEpoch() + 10 * 60 * 1000; });
    GroupMessageDispatcher texts(*group, std::move(processor), *core, *core);
    qint64 textMs = 0;
    connect(&texts, &IMessageDispatcher::messageSent, this,
            [&textMs](DispatchedMessageId, const Message& message) {
                if (textMs == 0) {
                    textMs = message.timestamp.toMSecsSinceEpoch();
                }
            });
    SendingForm sending(*core, group.get(), *log, texts, *settings, *documents, *smileys, style,
                        messages, friendList, groupList);
    QStringList paths;
    for (const QString& name : names) {
        paths.append(file(name, QByteArray(size, 'k')));
        QVERIFY(!paths.last().isEmpty());
    }
    QSignalSpy started(core.get(), &Core::groupFileSendStarted);

    texts.sendMessage(false, QStringLiteral("Here it is"));
    QVERIFY(textMs > 0);
    sending.send(way, paths);
    QCOMPARE(started.count(), names.size());
    qint64 before = textMs;
    for (const QList<QVariant>& args : started) {
        const qint64 sentMs = args.at(6).toLongLong();
        QVERIFY2(sentMs > before, qPrintable(QStringLiteral("%1 ms after").arg(sentMs - before)));
        before = sentMs;
    }
}

/** With KHANDAQ_MEDIA_SEND_SHOTS naming a folder, pictures for the eyes: the dialog with its choice, and the offer. */
void TestMediaSend::mediaSendShots()
{
    const QString shots = qEnvironmentVariable("KHANDAQ_MEDIA_SEND_SHOTS");
    if (shots.isEmpty()) {
        QSKIP("KHANDAQ_MEDIA_SEND_SHOTS names no folder");
    }
    QDir().mkpath(shots);
    const QString photo = file(QStringLiteral("IMG_20261201_091530.jpg"), camera);
    const QString plan = file(QStringLiteral("plan.pdf"), QByteArray("%PDF-1.4 plan"));
    for (const Settings::ThemeMode mode : {Settings::ThemeMode::Light, Settings::ThemeMode::Dark}) {
        settings->setThemeMode(mode);
        AirStyle::instance().follow(*settings, style, nullptr);
        const QString tail = mode == Settings::ThemeMode::Dark ? QStringLiteral("-dark") : QStringLiteral("-light");
        form->offer({photo, plan});
        AirDialog* const dialog = dialogIn(form.get());
        QVERIFY(dialog);
        QTest::qWait(300);
        QVERIFY(form->grab().save(QDir(shots).filePath(QStringLiteral("dialog") + tail + QStringLiteral(".png"))));
        dialog->cancel();
        QTRY_VERIFY(!dialogIn(form.get()));
        form->offer({photo, file(QStringLiteral("IMG_2050.jpg"), camera)});
        AirDialog* const album = dialogIn(form.get());
        QVERIFY(album);
        QTest::qWait(300);
        QVERIFY(form->grab().save(QDir(shots).filePath(QStringLiteral("album") + tail + QStringLiteral(".png"))));
        album->cancel();
        QTRY_VERIFY(!dialogIn(form.get()));
        const QString broken = file(QStringLiteral("broken.jpg"), QByteArray("not a picture at all"));
        GenericChatForm::offerAsFiles(form.get(), {broken}, [] {});
        AirDialog* const offer = dialogIn(form.get());
        QVERIFY(offer);
        QTest::qWait(300);
        QVERIFY(form->grab().save(QDir(shots).filePath(QStringLiteral("offer") + tail + QStringLiteral(".png"))));
        offer->cancel();
        QTRY_VERIFY(!dialogIn(form.get()));
    }
    settings->setThemeMode(Settings::ThemeMode::Light);
    AirStyle::instance().follow(*settings, style, nullptr);
    // The viewer of a photo whose orientation is 6: upright, as its bubble draws it.
    QImage scene(320, 160, QImage::Format_RGB32);
    scene.fill(qRgb(30, 110, 200));
    {
        QPainter painter(&scene);
        painter.fillRect(QRect(0, 0, 320, 40), qRgb(230, 200, 40));
        painter.fillRect(QRect(0, 120, 320, 40), qRgb(40, 140, 60));
    }
    QByteArray encoded;
    QBuffer buffer(&encoded);
    QVERIFY(buffer.open(QIODevice::WriteOnly) && scene.save(&buffer, "JPEG", 90));
    // Its Exif: the orientation alone, 6, as a client writes it (docs/MEDIA-METADATA.md section 3.1).
    const QByteArray tiff = MC::orientationTiff(6);
    QByteArray exif("\xFF\xE1", 2);
    exif.append(static_cast<char>(0)).append(static_cast<char>(2 + 6 + tiff.size()));
    exif += QByteArray("Exif\0\0", 6) + tiff;
    const QString turned = file(QStringLiteral("turned-scene.jpg"), encoded.left(2) + exif + encoded.mid(2));
    QCOMPARE(MC::orientationOf(readFile(turned)), 6);
    auto* const viewer = new ImageViewerWidget(turned);
    viewer->resize(900, 640);
    QVERIFY(QTest::qWaitForWindowExposed(viewer));
    QTest::qWait(300);
    QVERIFY(viewer->grab().save(QDir(shots).filePath(QStringLiteral("viewer.png"))));
    viewer->close();
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    TestMediaSend test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "mediasend_test.moc"
