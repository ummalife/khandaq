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

// KHANDAQ (01.12.2026, inbox #107): a click on the picture of a photo, of a video or of a cell of
// an album in the transcript. It did nothing: in the scene of the transcript the release of a press
// that nobody took comes to nobody, and the box of a picture took no press. The clicks here go to
// the viewport of a ChatWidget, as the pointer's do. A drag selects, as it did.

#include "src/chatlog/chatline.h"
#include "src/chatlog/chatlinecontent.h"
#include "src/chatlog/chatlinecontentproxy.h"
#include "src/chatlog/chatwidget.h"
#include "src/chatlog/content/airalbumgrid.h"
#include "src/chatlog/content/filetransferwidget.h"
#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/core/toxfile.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/airalbum.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airvideoframe.h"
#include "src/model/friend.h"
#include "src/model/sessionchatlog.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airvideoplayer.h"
#include "src/widget/style.h"
#include "src/widget/tool/imageviewerwidget.h"
#include "src/widget/tool/imessageboxmanager.h"

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoresettings.h"

#include <QApplication>
#include <QColor>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QFileInfo>
#include <QGraphicsProxyWidget>
#include <QImage>
#include <QKeyEvent>
#include <QLabel>
#include <QMouseEvent>
#include <QPointer>
#include <QPushButton>
#include <QScrollBar>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QVBoxLayout>
#include <QtTest/QtTest>

#include <algorithm>
#include <iterator>
#include <memory>
#include <tuple>

namespace {
ToxPk keyOf(uint8_t fill)
{
    uint8_t bytes[ToxPk::size];
    std::fill(std::begin(bytes), std::end(bytes), fill);
    return ToxPk(bytes);
}

/** Shows no dialog, and keeps what the system was asked to open. */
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
    void confirmExecutableOpen(const QFileInfo& file) override
    {
        opened.append(file.filePath());
    }

    QStringList opened;
};

Message textAt(const QString& content, qint64 timeMs)
{
    Message message;
    message.content = content;
    message.isAction = false;
    message.timestamp = QDateTime::fromMSecsSinceEpoch(timeMs);
    return message;
}

/** The viewer that shows a picture now; null for none. */
ImageViewerWidget* viewer()
{
    for (QWidget* const window : QApplication::topLevelWidgets()) {
        auto* const shown = qobject_cast<ImageViewerWidget*>(window);
        if (shown && shown->isVisible()) {
            return shown;
        }
    }
    return nullptr;
}
} // namespace

class TestChatPreviewClick : public QObject
{
    Q_OBJECT
public:
    explicit TestChatPreviewClick(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void cleanupTestCase();
    void init();
    void cleanup();

    void aClickOnAPhotoOpensItInTheViewer();
    void theSecondClickOfADoubleOneLeavesTheViewerOpen();
    void aClickOnAVideoOpensIt();
    void aDragFromAPhotoSelectsAndOpensNothing();
    void anyOtherButtonOpensNothing();
    void aClickOnACellOfAnAlbumOpensTheAlbum();
    void aClickOnACellThatWaitsForShowShowsIt();
    void aCellOfAVideoSaysItsLength();
    void theViewerOfAnAlbumSavesTheItemShown();
    void anAlbumIsLaidOutByTheShapesOfItsPictures();
    void theViewerOfAnAlbumMarksAVideoAndSaysItsLength();
    void theViewerSaysAPictureIsAPreview();
    void aViewerOfAnEntryThatEndsCloses();

private:
    /** A chat of kind with the files in log between words of it. */
    void open(ChatWidget::Kind kind = ChatWidget::Kind::Person);
    /** Waits until the view lays its lines out no more: it does so on a timer. */
    void settle();
    /** A file of the person in log; with a path it came whole, without one it waits. */
    void receive(uint32_t number, const QString& fileName, const QString& path,
                 const QByteArray& fileId = QByteArray());
    /** Writes a photo of one colour; its path. */
    QString photo(const QString& fileName);
    /** The boxes of the pictures of the transcript, in its order. */
    QList<QWidget*> boxes() const;
    /** Waits until the first picture stands and nothing moves; the point of its middle. */
    QPoint pictureShown();
    /** The point of the viewport in the middle of box. */
    QPoint middleOf(const QWidget& box) const;
    /** The point of the viewport in the middle of the words of a message. */
    QPoint wordsPoint(const QString& words) const;
    void sendMouse(QEvent::Type type, const QPoint& at, Qt::MouseButton button = Qt::LeftButton);
    void click(const QPoint& at, Qt::MouseButton button = Qt::LeftButton);
    /** Moves the pointer held down from one point to the other, as a hand does: all the way. */
    void moveHeld(const QPoint& from, const QPoint& to);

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
    QTemporaryDir files;
    std::unique_ptr<SessionChatLog> log;
    std::unique_ptr<QWidget> host;
    ChatWidget* view = nullptr;
    /** The names of the held files the transcript said were accepted. */
    QStringList accepted;
    const ToxPk person = keyOf(0x22);
    const int doubleClickMs = QApplication::doubleClickInterval();
    qint64 start = 0;
};

void TestChatPreviewClick::initTestCase()
{
    // A Settings reads and writes the settings file of the Khandaq of this computer: it is made
    // only when that file lies in the home of the test.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/')) || !files.isValid()) {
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
}

void TestChatPreviewClick::cleanupTestCase()
{
    core.reset();
    documents.reset();
    smileys.reset();
    settings.reset();
}

void TestChatPreviewClick::init()
{
    if (!core) {
        QSKIP("No home of the test's own, for a transcript with files");
    }
    messages.opened.clear();
    accepted.clear();
    log.reset(new SessionChatLog(*core, friendList, groupList));
    start = QDateTime::currentMSecsSinceEpoch() - 3600000LL;
    log->onMessageReceived(person, textAt(QStringLiteral("The first words."), start));
}

void TestChatPreviewClick::cleanup()
{
    QApplication::setDoubleClickInterval(doubleClickMs);
    while (ImageViewerWidget* const shown = viewer()) {
        delete shown;
    }
    view = nullptr;
    host.reset();
    log.reset();
}

void TestChatPreviewClick::open(ChatWidget::Kind kind)
{
    log->onMessageReceived(person, textAt(QStringLiteral("The newest words."), start + 600000LL));
    host.reset(new QWidget());
    auto* const layout = new QVBoxLayout(host.get());
    layout->setContentsMargins(0, 0, 0, 0);
    view = new ChatWidget(*log, *core, *documents, *smileys, *settings, style, messages,
                          host.get(), kind);
    layout->addWidget(view);
    host->resize(560, 640);
    host->show();
    QVERIFY(QTest::qWaitForWindowExposed(host.get()));
    settle();
}

void TestChatPreviewClick::settle()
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

void TestChatPreviewClick::receive(uint32_t number, const QString& fileName, const QString& path,
                                   const QByteArray& fileId)
{
    const qint64 size = path.isEmpty() ? 64000 : QFileInfo(path).size();
    ToxFile file(number, 0, fileName, path, static_cast<uint64_t>(size), ToxFile::RECEIVING);
    file.resumeFileId = fileId;
    // In a group, one not written yet is here and held (inbox #106).
    file.held = path.isEmpty();
    log->onFileUpdated(person, file);
    if (!path.isEmpty()) {
        file.status = ToxFile::FINISHED;
        log->onFileUpdated(person, file);
    }
}

QString TestChatPreviewClick::photo(const QString& fileName)
{
    const QString path = files.filePath(fileName);
    QImage picture(QSize(300, 200), QImage::Format_RGB32);
    picture.fill(QColor(0x20, 0x40, 0xd0));
    return picture.save(path, "PNG") ? path : QString();
}

QList<QWidget*> TestChatPreviewClick::boxes() const
{
    QList<QWidget*> found;
    for (const ChatLine::Ptr& line : view->spokenLines()) {
        // A file, or an album, stands in the second part of its entry, under its author.
        const auto* const proxy =
            line ? qobject_cast<ChatLineContentProxy*>(line->getContent(1)) : nullptr;
        const QWidget* const widget = proxy ? proxy->getWidget() : nullptr;
        if (widget) {
            found += widget->findChildren<QWidget*>(QStringLiteral("filePreview"));
        }
    }
    return found;
}

QPoint TestChatPreviewClick::pictureShown()
{
    QElapsedTimer waited;
    waited.start();
    while (waited.elapsed() < 10000) {
        const QList<QWidget*> found = boxes();
        if (!found.isEmpty() && found.first()->isVisible()) {
            break;
        }
        QTest::qWait(50);
    }
    settle();
    const QList<QWidget*> found = boxes();
    return found.isEmpty() || !found.first()->isVisible() ? QPoint(-1, -1)
                                                          : middleOf(*found.first());
}

QPoint TestChatPreviewClick::middleOf(const QWidget& box) const
{
    // The proxy holds the widget the box lies in: the entry of a file, or the grid of an album.
    const QWidget* const root = box.window();
    if (!root->graphicsProxyWidget()) {
        return QPoint(-1, -1);
    }
    const QPointF inRoot(box.mapTo(root, box.rect().center()));
    return view->mapFromScene(root->graphicsProxyWidget()->mapToScene(inRoot));
}

QPoint TestChatPreviewClick::wordsPoint(const QString& words) const
{
    for (const ChatLine::Ptr& line : view->spokenLines()) {
        const ChatLineContent* const body = line ? line->getContent(1) : nullptr;
        if (body && body->getSpokenText().contains(words)) {
            return view->mapFromScene(body->sceneBoundingRect().center());
        }
    }
    return QPoint(-1, -1);
}

void TestChatPreviewClick::sendMouse(QEvent::Type type, const QPoint& at, Qt::MouseButton button)
{
    const Qt::MouseButton changed = type == QEvent::MouseMove ? Qt::NoButton : button;
    const Qt::MouseButtons held =
        type == QEvent::MouseButtonRelease ? Qt::MouseButtons() : Qt::MouseButtons(button);
    QMouseEvent event(type, at, view->viewport()->mapToGlobal(at), changed, held, Qt::NoModifier);
    QCoreApplication::sendEvent(view->viewport(), &event);
}

void TestChatPreviewClick::click(const QPoint& at, Qt::MouseButton button)
{
    sendMouse(QEvent::MouseButtonPress, at, button);
    sendMouse(QEvent::MouseButtonRelease, at, button);
}

void TestChatPreviewClick::moveHeld(const QPoint& from, const QPoint& to)
{
    const QPoint way = to - from;
    const int steps = qMax(1, way.manhattanLength() / 4);
    for (int step = 1; step <= steps; ++step) {
        sendMouse(QEvent::MouseMove, from + QPoint(way.x() * step / steps, way.y() * step / steps));
    }
}

void TestChatPreviewClick::aClickOnAPhotoOpensItInTheViewer()
{
    const QString path = photo(QStringLiteral("IMG_0500.png"));
    receive(1, QStringLiteral("IMG_0500.png"), path);
    open();
    const QPoint at = pictureShown();
    QVERIFY(view->viewport()->rect().contains(at));

    click(at);
    QTRY_VERIFY(viewer());
    QTest::qWait(100);
    int viewers = 0;
    for (const QWidget* const window : QApplication::topLevelWidgets()) {
        viewers += qobject_cast<const ImageViewerWidget*>(window) ? 1 : 0;
    }
    QCOMPARE(viewers, 1);
    QVERIFY(!view->hasTextToBeCopied());
    QVERIFY(messages.opened.isEmpty());
}

void TestChatPreviewClick::theSecondClickOfADoubleOneLeavesTheViewerOpen()
{
    // However long the test takes, the next press is the second click of a double one.
    QApplication::setDoubleClickInterval(600000);
    const QString path = photo(QStringLiteral("IMG_0501.png"));
    const QPointer<ImageViewerWidget> shown = new ImageViewerWidget(path);
    QVERIFY(QTest::qWaitForWindowExposed(shown.data()));
    QTest::mouseClick(shown.data(), Qt::LeftButton);
    QVERIFY(shown);
    QVERIFY(shown->isVisible());

    // A press that is none of a double one closes it, as before.
    QApplication::setDoubleClickInterval(1);
    QTest::qWait(20);
    QTest::mousePress(shown.data(), Qt::LeftButton);
    QTRY_VERIFY(!shown || !shown->isVisible());
}

void TestChatPreviewClick::aClickOnAVideoOpensIt()
{
    if (!AirVideoFrame::canRead()) {
        QSKIP("This FFmpeg cannot read a video");
    }
    const QString path = files.filePath(QStringLiteral("clip.mp4"));
    QVERIFY(QFile::copy(QStringLiteral(":/videos/video-halves.mp4"), path));
    receive(2, QStringLiteral("clip.mp4"), path);
    open();
    const QPoint at = pictureShown();
    QVERIFY(view->viewport()->rect().contains(at));

    // KHANDAQ (MED-04, 10.12.2026): it plays in the viewer of the app, at once; nothing goes to the
    // system's player.
    click(at);
    QTRY_VERIFY(viewer());
    QCOMPARE(viewer()->shownPath(), path);
    QTRY_VERIFY(AirVideoPlayer::instance().isReady());
    QCOMPARE(AirVideoPlayer::instance().path(), path);
    QVERIFY(AirVideoPlayer::instance().isPlaying());
    QTest::qWait(100);
    QVERIFY(messages.opened.isEmpty());
    // It stops with the viewer.
    viewer()->close();
    QTRY_VERIFY(AirVideoPlayer::instance().path().isEmpty());
}

void TestChatPreviewClick::aDragFromAPhotoSelectsAndOpensNothing()
{
    const QString path = photo(QStringLiteral("IMG_0502.png"));
    receive(3, QStringLiteral("IMG_0502.png"), path);
    open();
    const QPoint at = pictureShown();
    const QPoint words = wordsPoint(QStringLiteral("The newest words."));
    QVERIFY(view->viewport()->rect().contains(at));
    QVERIFY(view->viewport()->rect().contains(words));

    // Away from where it was pressed and back there, past the distance that starts a selection.
    const QPoint further = at + QPoint(QApplication::startDragDistance() + 20, 0);
    sendMouse(QEvent::MouseButtonPress, at);
    moveHeld(at, further);
    moveHeld(further, at);
    sendMouse(QEvent::MouseButtonRelease, at);
    QTest::qWait(200);
    QVERIFY(!viewer());

    // To the words under it: it selects the entries on its way, as a drag from words does.
    sendMouse(QEvent::MouseButtonPress, at);
    moveHeld(at, words);
    sendMouse(QEvent::MouseButtonRelease, words);
    QVERIFY(view->hasTextToBeCopied());
    const QString selected = view->getSelectedText();
    QVERIFY2(selected.contains(QStringLiteral("The newest words.")), qPrintable(selected));
    QTest::qWait(200);
    QVERIFY(!viewer());

    // A drag across words selects them, and the box it never touched opens nothing.
    const QPoint wordsFurther = words + QPoint(QApplication::startDragDistance() + 20, 0);
    sendMouse(QEvent::MouseButtonPress, words);
    moveHeld(words, wordsFurther);
    QVERIFY(view->hasTextToBeCopied());
    sendMouse(QEvent::MouseButtonRelease, wordsFurther);
    QTest::qWait(200);
    QVERIFY(!viewer());

    // From words into the box: the release over it is no click of it.
    sendMouse(QEvent::MouseButtonPress, words);
    moveHeld(words, at);
    sendMouse(QEvent::MouseButtonRelease, at);
    QVERIFY(view->hasTextToBeCopied());
    QTest::qWait(200);
    QVERIFY(!viewer());

    // A click after them is a click.
    click(at);
    QTRY_VERIFY(viewer());
}

void TestChatPreviewClick::anyOtherButtonOpensNothing()
{
    const QString path = photo(QStringLiteral("IMG_0503.png"));
    receive(4, QStringLiteral("IMG_0503.png"), path);
    open();
    const QPoint at = pictureShown();
    QVERIFY(view->viewport()->rect().contains(at));

    for (const Qt::MouseButton button : {Qt::RightButton, Qt::MiddleButton}) {
        click(at, button);
    }
    QTest::qWait(200);
    QVERIFY(!viewer());
    QVERIFY(messages.opened.isEmpty());
}

void TestChatPreviewClick::aClickOnACellOfAnAlbumOpensTheAlbum()
{
    Air::Album::Tag tag;
    tag.albumId = QByteArray(Air::Album::albumIdBytes, '\x41');
    tag.count = 2;
    for (int index = 0; index < tag.count; ++index) {
        tag.index = index;
        const QString name = QStringLiteral("sea %1.png").arg(index);
        receive(static_cast<uint32_t>(10 + index), name, photo(name), Air::Album::makeTag(tag));
    }
    open();
    QTRY_COMPARE(boxes().size(), 2);
    settle();
    const QPoint at = middleOf(*boxes().at(1));
    QVERIFY(view->viewport()->rect().contains(at));

    click(at);
    QTRY_VERIFY(viewer());
    QVERIFY(messages.opened.isEmpty());
}

void TestChatPreviewClick::aClickOnACellThatWaitsForShowShowsIt()
{
    Air::Album::Tag tag;
    tag.albumId = QByteArray(Air::Album::albumIdBytes, '\x42');
    tag.count = 2;
    for (int index = 0; index < tag.count; ++index) {
        tag.index = index;
        // In a group: here already, and held until Show (ToxFile::held, inbox #106).
        receive(static_cast<uint32_t>(20 + index), QStringLiteral("dunes %1.png").arg(index),
                QString(), Air::Album::makeTag(tag));
    }
    open(ChatWidget::Kind::Group);
    connect(view, &ChatWidget::heldFileAccepted, this,
            [this](const ToxFile& file) { accepted.append(file.fileName); });
    QTRY_COMPARE(boxes().size(), 2);
    settle();
    const QPoint at = middleOf(*boxes().at(0));
    QVERIFY(view->viewport()->rect().contains(at));

    click(at);
    QTRY_COMPARE(accepted, QStringList{QStringLiteral("dunes 0.png")});
    QTest::qWait(100);
    QCOMPARE(accepted.size(), 1);
    QVERIFY(!viewer());
}

/**
 * KHANDAQ (task 14, 03.12.2026, DESIGN-media-albums.md 1.2): a cell of a video says its length at
 * its top start corner, on the plate of what stands over a picture, as a single video does. Its
 * first frame is blue on the left, so the plate darkens the blue there.
 */
void TestChatPreviewClick::aCellOfAVideoSaysItsLength()
{
    if (!AirVideoFrame::canRead()) {
        QSKIP("This FFmpeg cannot read a video");
    }
    Air::Album::Tag tag;
    tag.albumId = QByteArray(Air::Album::albumIdBytes, '\x43');
    tag.count = 2;
    tag.videos = 1;
    tag.index = 0;
    const QString clip = files.filePath(QStringLiteral("clip 0.mp4"));
    QVERIFY(QFile::copy(QStringLiteral(":/videos/video-halves.mp4"), clip));
    receive(30, QStringLiteral("clip 0.mp4"), clip, Air::Album::makeTag(tag));
    tag.index = 1;
    receive(31, QStringLiteral("sea 1.png"), photo(QStringLiteral("sea 1.png")),
            Air::Album::makeTag(tag));
    open();
    QTRY_COMPARE(boxes().size(), 2);
    settle();
    QWidget* const cell = boxes().at(0);
    QVERIFY(cell->width() > 80);
    // Inside the plate, before its words, and under it, in the same blue of the frame.
    const auto darker = [cell] {
        const QImage shot = cell->grab().toImage();
        const QColor onPlate = shot.pixelColor(9, 16);
        const QColor under = shot.pixelColor(9, 48);
        return under.blue() > 100 && qGray(onPlate.rgb()) + 20 < qGray(under.rgb());
    };
    QTRY_VERIFY_WITH_TIMEOUT(darker(), 10000);
}

/**
 * KHANDAQ (task 14, part 2, 03.12.2026, DESIGN-media-albums.md 4.3): once every cell of an album
 * shows its picture, the grid is laid out by their shapes, a landscape beside a portrait wider
 * than it and both as high, instead of two squares; the entry takes the height of that grid.
 */
void TestChatPreviewClick::anAlbumIsLaidOutByTheShapesOfItsPictures()
{
    Air::Album::Tag tag;
    tag.albumId = QByteArray(Air::Album::albumIdBytes, '\x45');
    tag.count = 2;
    const QSize sizes[] = {QSize(300, 200), QSize(200, 300)};
    for (int index = 0; index < tag.count; ++index) {
        tag.index = index;
        const QString name = QStringLiteral("shore %1.png").arg(index);
        const QString path = files.filePath(name);
        QImage picture(sizes[index], QImage::Format_RGB32);
        picture.fill(QColor(0x20, 0x80, 0x40));
        QVERIFY(picture.save(path, "PNG"));
        receive(static_cast<uint32_t>(50 + index), name, path, Air::Album::makeTag(tag));
    }
    open();
    QTRY_COMPARE(boxes().size(), 2);
    AirAlbumGrid* grid = nullptr;
    for (const ChatLine::Ptr& line : view->spokenLines()) {
        const auto* const proxy =
            line ? qobject_cast<ChatLineContentProxy*>(line->getContent(1)) : nullptr;
        if (auto* const found = proxy ? qobject_cast<AirAlbumGrid*>(proxy->getWidget()) : nullptr) {
            grid = found;
        }
    }
    if (grid == nullptr) {
        QFAIL("The album has no grid");
    }
    QTRY_COMPARE_WITH_TIMEOUT(grid->cellShapes(), (QVector<int>{1500, 667}), 10000);
    settle();

    const int width = qBound(1, grid->width(), AirAlbumGrid::gridWidth);
    int height = 0;
    const QVector<QRect> shaped =
        Air::Album::drawnShapedCells({1500, 667}, width, false, &height);
    const QList<FileTransferWidget*> entries = grid->findChildren<FileTransferWidget*>();
    QCOMPARE(entries.size(), 2);
    for (const FileTransferWidget* const entry : entries) {
        const int index = entry->file().fileName == QStringLiteral("shore 0.png") ? 0 : 1;
        QCOMPARE(entry->geometry(), shaped.at(index));
    }
    QVERIFY(shaped.at(0).width() > 2 * shaped.at(1).width());
    QCOMPARE(shaped.at(0).height(), shaped.at(1).height());
    QVERIFY(height < width / 2);
    QCOMPARE(grid->heightForWidth(grid->width()), height);
    QTRY_COMPARE(grid->height(), height);
}

/**
 * KHANDAQ (task 14, 03.12.2026, DESIGN-media-albums.md 1.4): the viewer of an album has Save, which
 * copies the item shown, the one it was paged to as well, to where the person chose.
 */
void TestChatPreviewClick::theViewerOfAnAlbumSavesTheItemShown()
{
    Air::Album::Tag tag;
    tag.albumId = QByteArray(Air::Album::albumIdBytes, '\x44');
    tag.count = 2;
    QStringList paths;
    for (int index = 0; index < tag.count; ++index) {
        tag.index = index;
        const QString name = QStringLiteral("dune %1.png").arg(index);
        paths.append(photo(name));
        receive(static_cast<uint32_t>(40 + index), name, paths.last(), Air::Album::makeTag(tag));
    }
    // The second is another picture, so that the copies tell which one went.
    QImage other(QSize(120, 80), QImage::Format_RGB32);
    other.fill(QColor(0xd0, 0x60, 0x20));
    QVERIFY(other.save(paths.at(1), "PNG"));
    open();
    QTRY_COMPARE(boxes().size(), 2);
    settle();
    click(middleOf(*boxes().at(0)));
    QTRY_VERIFY(viewer());
    ImageViewerWidget* const shown = viewer();
    QCOMPARE(shown->shownPath(), paths.at(0));
    QPushButton* save = nullptr;
    for (QPushButton* const button : shown->findChildren<QPushButton*>()) {
        if (button->accessibleName() == QStringLiteral("Save")) {
            save = button;
        }
    }
    QVERIFY(save);
    QVERIFY(save->isVisible());

    const auto bytesOf = [](const QString& path) {
        QFile file(path);
        return file.open(QIODevice::ReadOnly) ? file.readAll() : QByteArray();
    };
    const QString first = files.filePath(QStringLiteral("saved first.png"));
    QFuture<bool> saved = shown->saveShownAs(first);
    saved.waitForFinished();
    QVERIFY(saved.result());
    QCOMPARE(bytesOf(first), bytesOf(paths.at(0)));

    // Paged on, Save takes that one, over a file of the name chosen.
    QTest::keyClick(shown, Qt::Key_Right);
    QCOMPARE(shown->shownPath(), paths.at(1));
    saved = shown->saveShownAs(first);
    saved.waitForFinished();
    QVERIFY(saved.result());
    QCOMPARE(bytesOf(first), bytesOf(paths.at(1)));
    QVERIFY(bytesOf(paths.at(0)) != bytesOf(paths.at(1)));
}


/**
 * KHANDAQ (task 14, 03.12.2026, DESIGN-media-albums.md 1.3): in the viewer of an album a video
 * shows, over its first picture, the mark of a video in the middle and its length at the top start
 * corner, as its cell does and in the same words; a photo shows neither. The marks take no click.
 * KHANDAQ (MED-04, 10.12.2026): a video paged to shows them until it is started (a click on the
 * middle or Space plays it in the app); one the viewer opens on plays at once, with its controls.
 */
void TestChatPreviewClick::theViewerOfAnAlbumMarksAVideoAndSaysItsLength()
{
    if (!AirVideoFrame::canRead()) {
        QSKIP("This FFmpeg cannot read a video");
    }
    const QString still = photo(QStringLiteral("viewer still.png"));
    const QString clip = files.filePath(QStringLiteral("viewer clip.mp4"));
    QVERIFY(QFile::copy(QStringLiteral(":/videos/video-halves.mp4"), clip));
    const qint64 lengthMs = Air::videoLengthMs(clip);
    QVERIFY(lengthMs > 0);

    auto* const shown = new ImageViewerWidget({still, clip}, 0, QString());
    QVERIFY(QTest::qWaitForWindowExposed(shown));
    QTest::keyClick(shown, Qt::Key_Right);
    QCOMPARE(shown->shownPath(), clip);
    QCOMPARE(shown->shownVideoLength(), AirStrings::durationText(lengthMs / 1000));
    QWidget* const marks = shown->findChild<QWidget*>(QStringLiteral("videoMarks"));
    if (marks == nullptr) {
        QFAIL("The viewer has nothing to stand over a video");
    }
    QTRY_VERIFY(marks->isVisible());
    QVERIFY(marks->testAttribute(Qt::WA_TransparentForMouseEvents));
    // Over the picture where the label draws it, not over the whole label: the label alone, drawn on black, shows
    // where its picture is (the first picture of this video has no black in it).
    QWidget* const label = marks->parentWidget();
    if (qobject_cast<QLabel*>(label) == nullptr) {
        QFAIL("The marks do not stand in the label of the picture");
    }
    QImage alone(label->size(), QImage::Format_RGB32);
    alone.fill(Qt::black);
    label->render(&alone, QPoint(), QRegion(), QWidget::RenderFlags());
    QRect picture;
    for (int y = 0; y < alone.height(); ++y) {
        for (int x = 0; x < alone.width(); ++x) {
            const QColor pixel = alone.pixelColor(x, y);
            if (qMax(pixel.red(), qMax(pixel.green(), pixel.blue())) > 40) {
                picture |= QRect(x, y, 1, 1);
            }
        }
    }
    QVERIFY(!picture.isEmpty());
    QVERIFY(picture != label->rect());
    const QRect got = marks->geometry();
    QVERIFY2(qAbs(got.left() - picture.left()) <= 1 && qAbs(got.top() - picture.top()) <= 1
                 && qAbs(got.right() - picture.right()) <= 1
                 && qAbs(got.bottom() - picture.bottom()) <= 1,
             qPrintable(QStringLiteral("%1,%2 %3x%4 over a picture at %5,%6 %7x%8")
                            .arg(got.x())
                            .arg(got.y())
                            .arg(got.width())
                            .arg(got.height())
                            .arg(picture.x())
                            .arg(picture.y())
                            .arg(picture.width())
                            .arg(picture.height())));

    // Drawn on a known ground: the white of the mark in the middle, the plate of the length at the
    // top start corner.
    QImage drawn(marks->size(), QImage::Format_ARGB32);
    const QColor ground(0x10, 0x30, 0xd0);
    drawn.fill(ground);
    marks->render(&drawn, QPoint(), QRegion(), QWidget::DrawChildren);
    const QColor middle = drawn.pixelColor(drawn.width() / 2, drawn.height() / 2);
    QVERIFY2(middle.red() > 230 && middle.green() > 230 && middle.blue() > 230,
             qPrintable(middle.name()));
    const QColor plate = drawn.pixelColor(12, 14);
    QVERIFY2(plate != ground, qPrintable(plate.name()));

    // The photo next to it: nothing over it.
    QTest::keyClick(shown, Qt::Key_Left);
    QCOMPARE(shown->shownPath(), still);
    QVERIFY(shown->shownVideoLength().isEmpty());
    QVERIFY(!marks->isVisible());
    // And back to the video.
    QTest::keyClick(shown, Qt::Key_Right);
    QCOMPARE(shown->shownPath(), clip);
    QVERIFY(marks->isVisible());
    delete shown;
}

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6): a viewer that shows the file of an entry that goes at its end
 * closes, alone or as the viewer of an album that holds it; one of another file stays.
 */
void TestChatPreviewClick::aViewerOfAnEntryThatEndsCloses()
{
    const QString ends = photo(QStringLiteral("IMG_0601.png"));
    const QString stays = photo(QStringLiteral("IMG_0602.png"));
    const QPointer<ImageViewerWidget> single = new ImageViewerWidget(ends);
    const QPointer<ImageViewerWidget> album = new ImageViewerWidget({stays, ends}, 0, QString());
    const QPointer<ImageViewerWidget> other = new ImageViewerWidget(stays);
    QVERIFY(QTest::qWaitForWindowExposed(single.data()));
    QVERIFY(QTest::qWaitForWindowExposed(album.data()));

    ImageViewerWidget::closeShowing(files.filePath(QStringLiteral("none.png")));
    QVERIFY(single && single->isVisible());
    QVERIFY(album && album->isVisible());

    ImageViewerWidget::closeShowing(ends);
    QTRY_VERIFY(!single || !single->isVisible());
    QTRY_VERIFY(!album || !album->isVisible());
    QVERIFY2(other && other->isVisible(), "the viewer of another file closed");
    other->close();
}

/**
 * KHANDAQ (inbox #137, 04.12.2026): a picture a new member got as a preview says so in its viewer,
 * under the picture and to a screen reader (docs/DESIGN-history-new-members.md, rule 31); in the
 * viewer of an album under the item that is one only, after the caption.
 */
void TestChatPreviewClick::theViewerSaysAPictureIsAPreview()
{
    const QString words = AirStrings::text(AirStrings::Text::HistoryPreviewOnly);
    const QString still = photo(QStringLiteral("preview still.png"));
    const QString other = photo(QStringLiteral("preview other.png"));
    QVERIFY(!still.isEmpty() && !other.isEmpty());

    auto* const single = new ImageViewerWidget(still);
    QVERIFY(QTest::qWaitForWindowExposed(single));
    QVERIFY(single->shownWords().isEmpty());
    single->setNote(0, words);
    QCOMPARE(single->shownWords(), words);
    QCOMPARE(single->accessibleDescription(), words);
    single->setNote(0, QString());
    QVERIFY(single->shownWords().isEmpty());
    QVERIFY(single->accessibleDescription().isEmpty());
    delete single;

    const QString caption = QStringLiteral("Dunes at dusk");
    auto* const album = new ImageViewerWidget({still, other}, 0, caption);
    QVERIFY(QTest::qWaitForWindowExposed(album));
    album->setNote(1, words);
    QCOMPARE(album->shownWords(), caption);
    QVERIFY(album->accessibleDescription().isEmpty());
    QTest::keyClick(album, album->layoutDirection() == Qt::RightToLeft ? Qt::Key_Left
                                                                       : Qt::Key_Right);
    QCOMPARE(album->shownPath(), other);
    QCOMPARE(album->shownWords(), caption + QLatin1Char('\n') + words);
    QCOMPARE(album->accessibleDescription(), words);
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
    TestChatPreviewClick test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "chatpreviewclick_test.moc"
