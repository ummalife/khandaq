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

// KHANDAQ (parity MED-02, 10.12.2026): Crop and rotate before a photo goes, on the desktop: the editor in our words,
// with the keyboard and the mouse; Edit photo on the line or the square of a photo in the dialog before files go, which
// the keyboard reaches; the edit that takes the photo's place and is what Send sends, the photo chosen never written,
// what did not go removed. KHANDAQ (11.12.2026): Edit photo's menu, and Draw and write: lines and dots in six colours,
// words asked for and moved by the mouse and the keys, Undo, the drawing in the photo's place (a crop drawn on, a
// drawing cropped), sent through the clean copy with the photo's colour profile. Every photo is made by the test.

#include "src/chatlog/content/filetransferwidget.h"
#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/airphoto.h"
#include "src/model/air/airmediaclean.h"
#include "src/model/air/airphotoedit.h"
#include "src/model/group.h"
#include "src/model/notes.h"
#include "src/model/sessionchatlog.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/model/air/airphotomarkup.h"
#include "src/widget/air/airnewcontact.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airphotoeditor.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/form/groupchatform.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"
#include "src/widget/translator.h"

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoresettings.h"

#include <QAbstractButton>
#include <QApplication>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QImageReader>
#include <QLabel>
#include <QLineF>
#include <QMenu>
#include <QPainter>
#include <QPointer>
#include <QRegularExpression>
#include <QSignalSpy>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QTextEdit>
#include <QtTest/QtTest>
#if QT_VERSION >= QT_VERSION_CHECK(5, 14, 0)
#include <QColorSpace>
#endif

#include <tox/tox.h>

#include <memory>

using AirText = AirStrings::Text;
namespace Edits = Air::PhotoEdit;
using Edits::Edit;
using Edits::Ratio;
namespace Markup = Air::PhotoMarkup;
using Markup::Colour;
using Markup::Mark;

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

/** A group's form that records what Send hands over instead of sending it. */
class RecordingForm : public GroupChatForm
{
public:
    using GroupChatForm::GroupChatForm;

    void offer(const QStringList& paths)
    {
        offerFiles(paths);
    }

    QString editsFolder() const
    {
        return photoEditsFolder();
    }

    QString mediaFolder() const
    {
        return sentMediaFolder();
    }

    QStringList sent;
    int sends = 0;

protected:
    void sendPreparedFiles(const QStringList& paths) override
    {
        sent = paths;
        ++sends;
    }
    void sendPreparedAlbum(const QStringList& paths, const QString&, bool) override
    {
        sent = paths;
        ++sends;
    }
};

const QRgb red = qRgb(255, 0, 0);
const QRgb green = qRgb(0, 200, 0);
const QRgb blue = qRgb(0, 0, 255);
const QRgb white = qRgb(255, 255, 255);

/** Four quarters: red at the top left, green at the top right, blue at the bottom left, white. */
QImage quarters(const QSize& size)
{
    QImage picture(size, QImage::Format_RGB32);
    QPainter painter(&picture);
    const int halfWidth = size.width() / 2;
    const int halfHeight = size.height() / 2;
    painter.fillRect(QRect(0, 0, halfWidth, halfHeight), QColor(red));
    painter.fillRect(QRect(halfWidth, 0, size.width() - halfWidth, halfHeight), QColor(green));
    painter.fillRect(QRect(0, halfHeight, halfWidth, size.height() - halfHeight), QColor(blue));
    painter.fillRect(QRect(halfWidth, halfHeight, size.width() - halfWidth, size.height() - halfHeight),
                     QColor(white));
    return picture;
}

bool near(QRgb a, QRgb b, int tolerance)
{
    return std::abs(qRed(a) - qRed(b)) <= tolerance && std::abs(qGreen(a) - qGreen(b)) <= tolerance
           && std::abs(qBlue(a) - qBlue(b)) <= tolerance;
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

AirPhotoEditor* editorIn(QWidget* window)
{
    for (AirPhotoEditor* const editor : window->findChildren<AirPhotoEditor*>()) {
        if (editor->isVisible()) {
            return editor;
        }
    }
    return nullptr;
}

QAbstractButton* buttonIn(QWidget* parent, const char* name)
{
    return parent->findChild<QAbstractButton*>(QLatin1String(name));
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

void click(QAbstractButton* button)
{
    QTest::mouseClick(button, Qt::LeftButton, Qt::NoModifier, button->rect().center());
}

AirPhotoMarkupEditor* markupIn(QWidget* window)
{
    for (AirPhotoMarkupEditor* const editor : window->findChildren<AirPhotoMarkupEditor*>()) {
        if (editor->isVisible()) {
            return editor;
        }
    }
    return nullptr;
}

/** Edit photo's menu, once it shows. */
QMenu* editMenu()
{
    const auto shown = [] {
        auto* const menu = qobject_cast<QMenu*>(QApplication::activePopupWidget());
        return menu && menu->objectName() == QLatin1String("photoEditMenu") ? menu : nullptr;
    };
    return QTest::qWaitFor([&shown] { return shown() != nullptr; }, 2000) ? shown() : nullptr;
}

/**
 * A key on Edit photo's menu, which takes it; then the window active again. The offscreen platform leaves no window
 * active once a popup is gone, its word of that coming a little later (macOS and Windows give the activation back to
 * the window the menu was over), and the focus an editor takes counts only in the active window.
 */
void keyOnMenu(QMenu* menu, Qt::Key key, QWidget* over)
{
    QTest::keyClick(menu, key);
    if (key == Qt::Key_Return || key == Qt::Key_Escape) {
        QWidget* const window = over->window();
        QTest::qWait(100);
        QApplication::setActiveWindow(window);
        QVERIFY(QTest::qWaitForWindowActive(window));
    }
}

/** Add text, while it asks. */
AirDialog* addTextIn(QWidget* window)
{
    for (AirDialog* const dialog : window->findChildren<AirDialog*>(QStringLiteral("photoMarkupAddText"))) {
        if (dialog->isVisible()) {
            return dialog;
        }
    }
    return nullptr;
}

/** A press at from in the photo's view, moved by by, let go. */
void drag(QWidget* view, const QPoint& from, const QPoint& by)
{
    QTest::mousePress(view, Qt::LeftButton, Qt::NoModifier, from);
    // Qt's test moves carry no buttons on some versions: the events are sent as a real move sends them.
    for (int step = 1; step <= 4; ++step) {
        const QPoint at = from + by * step / 4;
        QMouseEvent move(QEvent::MouseMove, at, view->mapToGlobal(at), Qt::NoButton, Qt::LeftButton,
                         Qt::NoModifier);
        QCoreApplication::sendEvent(view, &move);
    }
    QTest::mouseRelease(view, Qt::LeftButton, Qt::NoModifier, from + by);
}

} // namespace

class TestAirPhotoEditor : public QObject
{
    Q_OBJECT
public:
    explicit TestAirPhotoEditor(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void init();
    void cleanup();
    void cleanupTestCase();

    void theEditorSaysOurWordsAndCoversTheWindow();
    void theArrowsMoveTheFrameAndTabStaysInTheEditor();
    void escapeCancelsAndEnterIsDone();
    void theMouseDragsTheFrameByItsCornerEdgeAndInside();
    void proportionsRotateAndSetBack();
    void onlyAPhotoOffersEdit();
    void anEditTakesThePhotosPlaceAndThePhotoChosenStays();
    void aPhotoThatCannotBeReadSaysSo();
    void aDisplayP3PhotoGoesWithItsProfile();
    void theDialogsKeyboardReachesEditAndTheEditorKeepsIt();
    void sendSendsTheEditAndWhatDidNotGoIsRemoved();
    void anAlbumSendsItsEditInItsPlace();
    void editPhotoOffersBothEditors();
    void theMarkupEditorSaysOurWordsAndCoversTheWindow();
    void theMouseDrawsAndUndoTakesItBack();
    void wordsAreAskedForAndMoved();
    void markupEscapeCancelsAndEnterIsDone();
    void wordsAreDrawnWhereTheyStand();
    void aDrawingTakesThePhotosPlaceAndACropStartsFromIt();
    void sendSendsTheDrawing();
    void aDisplayP3PhotoDrawnOnKeepsItsProfile();
    void photoEditShots();

private:
    /** A photo of size made by the test, as a JPEG or a PNG, in the folder of the test. */
    QString photo(const QString& name, const QSize& size);
    /** Clicks Edit photo, takes Crop and rotate in its menu (Enter: the first, active) and waits for the editor. */
    AirPhotoEditor* openFrom(QAbstractButton* edit);
    /** Clicks Edit photo, takes Draw and write in its menu (Down, Enter) and waits for it. */
    AirPhotoMarkupEditor* markFrom(QAbstractButton* edit);
    /** A drag on the photo of Draw and write from one point of the picture to another. */
    static void drawLine(AirPhotoMarkupEditor* editor, const QPointF& from, const QPointF& to);
    void setupForm();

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
    std::unique_ptr<QWidget> window;
};

void TestAirPhotoEditor::initTestCase()
{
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
    // A core that is never started or told of a node: it stays off every network.
    core = Core::makeToxCore({}, coreSettings, noNodes);
    if (core) {
        groupNumber = core->createGroup(QStringLiteral("Photos"), TOX_GROUP_PRIVACY_STATE_PRIVATE);
    }
}

void TestAirPhotoEditor::init()
{
    files.reset(new QTemporaryDir());
    QVERIFY(files->isValid());
    window.reset(new QWidget());
    window->resize(1000, 700);
    window->show();
    QVERIFY(QTest::qWaitForWindowExposed(window.get()));
    QApplication::setActiveWindow(window.get());
    QVERIFY(QTest::qWaitForWindowActive(window.get()));
}

void TestAirPhotoEditor::cleanup()
{
    window.reset();
    form.reset();
    log.reset();
    dispatcher.reset();
    group.reset();
    // The edits removed later, as Qt deletes what was let go.
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
    files.reset();
}

void TestAirPhotoEditor::cleanupTestCase()
{
    core.reset();
    documents.reset();
    smileys.reset();
    settings.reset();
}

void TestAirPhotoEditor::setupForm()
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

QString TestAirPhotoEditor::photo(const QString& name, const QSize& size)
{
    const QString path = files->filePath(name);
    return quarters(size).save(path) ? path : QString();
}

AirPhotoEditor* TestAirPhotoEditor::openFrom(QAbstractButton* edit)
{
    if (!edit) {
        return nullptr;
    }
    click(edit);
    QMenu* const menu = editMenu();
    if (!menu) {
        return nullptr;
    }
    keyOnMenu(menu, Qt::Key_Return, edit);
    QWidget* const where = AirWindow::of(edit);
    // Read off the window's thread first.
    return QTest::qWaitFor([where] { return editorIn(where) != nullptr; }, 5000) ? editorIn(where) : nullptr;
}

AirPhotoMarkupEditor* TestAirPhotoEditor::markFrom(QAbstractButton* edit)
{
    if (!edit) {
        return nullptr;
    }
    click(edit);
    QMenu* const menu = editMenu();
    if (!menu) {
        return nullptr;
    }
    QTest::keyClick(menu, Qt::Key_Down);
    keyOnMenu(menu, Qt::Key_Return, edit);
    QWidget* const where = AirWindow::of(edit);
    return QTest::qWaitFor([where] { return markupIn(where) != nullptr; }, 5000) ? markupIn(where) : nullptr;
}

void TestAirPhotoEditor::drawLine(AirPhotoMarkupEditor* editor, const QPointF& from, const QPointF& to)
{
    const QPoint start = editor->onScreen(from).toPoint();
    drag(editor->canvas(), start, editor->onScreen(to).toPoint() - start);
}

/**
 * The editor covers the window it opens over: Cancel, Crop and rotate and Done on top, the proportions, Rotate and Set
 * back under the photo, every word ours; Set back is off while nothing changed, and the keyboard is on the photo.
 */
void TestAirPhotoEditor::theEditorSaysOurWordsAndCoversTheWindow()
{
    auto* const anchor = new QWidget(window.get());
    anchor->setFocusPolicy(Qt::StrongFocus);
    // A child made after its window showed shows only when told to, and only then takes the focus.
    anchor->show();
    anchor->setFocus();
    QVERIFY(anchor->hasFocus());
    const QPointer<AirPhotoEditor> editor =
        AirPhotoEditor::open(anchor, quarters(QSize(400, 300)), Edit(), [](const Edit&) {});
    QVERIFY(editor);
    QCOMPARE(editor->geometry(), window->rect());
    window->resize(1100, 760);
    QCoreApplication::processEvents();
    QCOMPARE(editor->geometry(), window->rect());
    QCOMPARE(editor->findChild<QLabel*>(QStringLiteral("photoEditorTitle"))->text(),
             AirStrings::text(AirText::PhotoCropTitle));
    QCOMPARE(editor->findChild<QLabel*>(QStringLiteral("photoEditorTitle"))->text(), QStringLiteral("Crop and rotate"));
    QCOMPARE(buttonIn(editor, "photoEditorCancel")->text(), QStringLiteral("Cancel"));
    QCOMPARE(buttonIn(editor, "photoEditorDone")->text(), QStringLiteral("Done"));
    QCOMPARE(buttonIn(editor, "photoRotate")->text(), QStringLiteral("Rotate"));
    QCOMPARE(buttonIn(editor, "photoSetBack")->text(), QStringLiteral("Set back"));
    QStringList ratios;
    for (const Ratio ratio : {Ratio::Original, Ratio::Square, Ratio::FourThree, Ratio::ThreeFour, Ratio::SixteenNine,
                              Ratio::NineSixteen}) {
        QAbstractButton* const chip =
            editor->findChild<QAbstractButton*>(QStringLiteral("photoRatio%1").arg(static_cast<int>(ratio)));
        QVERIFY(chip);
        QVERIFY(chip->isCheckable());
        QVERIFY(!chip->isChecked());
        ratios.append(chip->text());
    }
    QCOMPARE(ratios, (QStringList{QStringLiteral("Original"), QStringLiteral("1:1"), QStringLiteral("4:3"),
                                  QStringLiteral("3:4"), QStringLiteral("16:9"), QStringLiteral("9:16")}));
    QVERIFY(!buttonIn(editor, "photoSetBack")->isEnabled());
    QVERIFY(editor->canvas()->hasFocus());
    QCOMPARE(editor->canvas()->accessibleName(), QStringLiteral("Crop"));
    QCOMPARE(editor->accessibleName(), QStringLiteral("Crop and rotate"));
    // The whole photo is in the frame, fitted into the view.
    QCOMPARE(editor->edit(), Edit());
    const QRect frame = editor->frameOnScreen();
    QVERIFY(editor->canvas()->rect().contains(frame));
    QVERIFY(qAbs(frame.width() * 3 - frame.height() * 4) <= 8);
    editor->cancel();
    QVERIFY(anchor->hasFocus());
}

/**
 * The arrows move the frame on the picture, Alt with them moves its right and bottom edges, Shift ten times as far;
 * Tab goes round the editor's controls and never to what is behind it.
 */
void TestAirPhotoEditor::theArrowsMoveTheFrameAndTabStaysInTheEditor()
{
    const QPointer<AirPhotoEditor> editor =
        AirPhotoEditor::open(window.get(), quarters(QSize(400, 300)), Edit(), [](const Edit&) {});
    QVERIFY(editor);
    QWidget* const view = editor->canvas();
    QVERIFY(view->hasFocus());
    // A step is a hundredth of the shorter side: 3.
    QTest::keyClick(view, Qt::Key_Left, Qt::AltModifier);
    QCOMPARE(editor->edit().crop, QRect(0, 0, 397, 300));
    QTest::keyClick(view, Qt::Key_Right);
    QCOMPARE(editor->edit().crop, QRect(3, 0, 397, 300));
    // Never off the picture.
    QTest::keyClick(view, Qt::Key_Right, Qt::ShiftModifier);
    QCOMPARE(editor->edit().crop, QRect(3, 0, 397, 300));
    QTest::keyClick(view, Qt::Key_Up, Qt::AltModifier | Qt::ShiftModifier);
    QCOMPARE(editor->edit().crop, QRect(3, 0, 397, 270));
    QTest::keyClick(view, Qt::Key_Down, Qt::ShiftModifier);
    QCOMPARE(editor->edit().crop, QRect(3, 30, 397, 270));
    QVERIFY(buttonIn(editor, "photoSetBack")->isEnabled());

    QStringList round;
    for (int i = 0; i < 11; ++i) {
        QWidget* const focused = QApplication::focusWidget();
        QVERIFY(focused);
        QVERIFY2(editor->isAncestorOf(focused), qPrintable(focused->objectName()));
        round.append(focused->objectName());
        QTest::keyClick(focused, Qt::Key_Tab);
    }
    QCOMPARE(round, (QStringList{QStringLiteral("photoCanvas"), QStringLiteral("photoRatio1"),
                                 QStringLiteral("photoRatio2"), QStringLiteral("photoRatio3"),
                                 QStringLiteral("photoRatio4"), QStringLiteral("photoRatio5"),
                                 QStringLiteral("photoRatio6"), QStringLiteral("photoRotate"),
                                 QStringLiteral("photoSetBack"), QStringLiteral("photoEditorCancel"),
                                 QStringLiteral("photoEditorDone")}));
    // Round again, and back.
    QVERIFY(editor->canvas()->hasFocus());
    QTest::keyClick(QApplication::focusWidget(), Qt::Key_Backtab);
    QVERIFY(buttonIn(editor, "photoEditorDone")->hasFocus());
    editor->cancel();
}

/** Esc closes with nothing done and the focus back where it was; Enter is Done, with the edit made. */
void TestAirPhotoEditor::escapeCancelsAndEnterIsDone()
{
    auto* const anchor = new QWidget(window.get());
    anchor->setFocusPolicy(Qt::StrongFocus);
    // A child made after its window showed shows only when told to, and only then takes the focus.
    anchor->show();
    anchor->setFocus();
    QVERIFY(anchor->hasFocus());
    int done = 0;
    Edit made;
    QPointer<AirPhotoEditor> editor = AirPhotoEditor::open(anchor, quarters(QSize(400, 300)), Edit(),
                                                           [&done, &made](const Edit& edit) {
                                                               ++done;
                                                               made = edit;
                                                           });
    QSignalSpy finished(editor.data(), &AirPhotoEditor::finished);
    QTest::keyClick(editor->canvas(), Qt::Key_Left, Qt::AltModifier);
    QTest::keyClick(editor->canvas(), Qt::Key_Escape);
    QCOMPARE(finished.count(), 1);
    QCOMPARE(finished.at(0).at(0).toBool(), false);
    QCOMPARE(done, 0);
    QVERIFY(editor->isHidden());
    QVERIFY(anchor->hasFocus());
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
    QVERIFY(!editor);

    editor = AirPhotoEditor::open(anchor, quarters(QSize(400, 300)), Edit(), [&done, &made](const Edit& edit) {
        ++done;
        made = edit;
    });
    QTest::keyClick(editor->canvas(), Qt::Key_Left, Qt::AltModifier);
    editor->rotate();
    editor->canvas()->setFocus();
    QTest::keyClick(editor->canvas(), Qt::Key_Return);
    QCOMPARE(done, 1);
    QCOMPARE(made.turns, 1);
    QCOMPARE(Edits::frameOf(made, QSize(400, 300)), QRect(0, 3, 300, 397));
    // Enter on a control presses that control.
    editor = AirPhotoEditor::open(anchor, quarters(QSize(400, 300)), Edit(), [&done](const Edit&) { ++done; });
    QAbstractButton* const rotate = buttonIn(editor, "photoRotate");
    rotate->setFocus(Qt::TabFocusReason);
    QTest::keyClick(rotate, Qt::Key_Return);
    QCOMPARE(editor->edit().turns, 1);
    QVERIFY(editor->isVisible());
    QTest::keyClick(rotate, Qt::Key_Escape);
    QCOMPARE(done, 1);
}

/** The frame is dragged by a corner, an edge and its inside; the picture's pixels follow the screen's. */
void TestAirPhotoEditor::theMouseDragsTheFrameByItsCornerEdgeAndInside()
{
    const QPointer<AirPhotoEditor> editor =
        AirPhotoEditor::open(window.get(), quarters(QSize(400, 300)), Edit(), [](const Edit&) {});
    QWidget* const view = editor->canvas();
    const QRect frame = editor->frameOnScreen();
    const double scale = frame.width() / 400.0;
    // The bottom right corner, half the frame up and to the left.
    drag(view, frame.bottomRight(), QPoint(-frame.width() / 2, -frame.height() / 2));
    QRect crop = editor->edit().crop;
    QCOMPARE(crop.topLeft(), QPoint(0, 0));
    QVERIFY2(qAbs(crop.width() - 200) <= 3 && qAbs(crop.height() - 150) <= 3,
             qPrintable(QStringLiteral("%1x%2").arg(crop.width()).arg(crop.height())));
    // Its inside, to the right and down.
    const QRect small = editor->frameOnScreen();
    drag(view, small.center(), QPoint(qRound(100 * scale), qRound(50 * scale)));
    crop = editor->edit().crop;
    QVERIFY2(qAbs(crop.x() - 100) <= 2 && qAbs(crop.y() - 50) <= 2,
             qPrintable(QStringLiteral("%1,%2").arg(crop.x()).arg(crop.y())));
    // Its left edge, to the left as far as the picture goes.
    const QRect moved = editor->frameOnScreen();
    drag(view, QPoint(moved.left(), moved.center().y()), QPoint(-frame.width(), 0));
    crop = editor->edit().crop;
    QCOMPARE(crop.x(), 0);
    QVERIFY(qAbs(crop.right() + 1 - 300) <= 3);
    // A press outside the frame holds nothing.
    const Edit before = editor->edit();
    drag(view, QPoint(2, 2), QPoint(30, 30));
    QCOMPARE(editor->edit(), before);
    editor->cancel();
}

/**
 * A proportion holds the frame (the largest of it where the frame was); pressed again it lets go; Rotate turns the
 * photo and the frame a quarter to the left with their proportion; Set back takes every change back.
 */
void TestAirPhotoEditor::proportionsRotateAndSetBack()
{
    const QPointer<AirPhotoEditor> editor =
        AirPhotoEditor::open(window.get(), quarters(QSize(400, 300)), Edit(), [](const Edit&) {});
    QAbstractButton* const square = buttonIn(editor, "photoRatio2");
    QAbstractButton* const fourThree = buttonIn(editor, "photoRatio3");
    QAbstractButton* const threeFour = buttonIn(editor, "photoRatio4");
    QAbstractButton* const setBack = buttonIn(editor, "photoSetBack");
    click(square);
    QVERIFY(square->isChecked());
    QCOMPARE(editor->edit().ratio, Ratio::Square);
    QCOMPARE(editor->edit().crop, QRect(50, 0, 300, 300));
    QVERIFY(setBack->isEnabled());
    // Pressed again: free, where it is.
    click(square);
    QVERIFY(!square->isChecked());
    QCOMPARE(editor->edit().ratio, Ratio::Free);
    QCOMPARE(editor->edit().crop, QRect(50, 0, 300, 300));
    click(fourThree);
    QVERIFY(fourThree->isChecked());
    QVERIFY(!square->isChecked());
    QCOMPARE(editor->edit().crop, QRect(0, 0, 400, 300));
    // A frame held to 4:3 and dragged by its corner stays 4:3.
    const QRect frame = editor->frameOnScreen();
    drag(editor->canvas(), frame.bottomRight(), QPoint(-frame.width() / 2, -10));
    const QRect held = editor->edit().crop;
    QVERIFY2(qAbs(held.width() * 3 - held.height() * 4) <= 4,
             qPrintable(QStringLiteral("%1x%2").arg(held.width()).arg(held.height())));
    QVERIFY(held.width() < 400);
    click(buttonIn(editor, "photoRotate"));
    QCOMPARE(editor->edit().turns, 1);
    QCOMPARE(editor->edit().ratio, Ratio::ThreeFour);
    QVERIFY(threeFour->isChecked());
    QVERIFY(!fourThree->isChecked());
    QCOMPARE(editor->edit().crop.size(), held.size().transposed());
    // The frame on the screen turned with it: taller than wide now.
    QVERIFY(editor->frameOnScreen().height() > editor->frameOnScreen().width());
    click(setBack);
    QCOMPARE(editor->edit(), Edit());
    QVERIFY(!setBack->isEnabled());
    for (QAbstractButton* const chip : {square, fourThree, threeFour}) {
        QVERIFY(!chip->isChecked());
    }
    // Original is the photo's own: the whole of it, turned or not.
    click(buttonIn(editor, "photoRatio1"));
    QCOMPARE(Edits::frameOf(editor->edit(), QSize(400, 300)), QRect(0, 0, 400, 300));
    QVERIFY(setBack->isEnabled());
    editor->cancel();
}

/** Edit photo stands on the line or the square of a JPEG or a PNG, never of another file, a GIF or a video. */
void TestAirPhotoEditor::onlyAPhotoOffersEdit()
{
    const QStringList paths{photo(QStringLiteral("sea.jpg"), QSize(80, 60)),
                            photo(QStringLiteral("map.png"), QSize(80, 60)),
                            files->filePath(QStringLiteral("moving.gif")), files->filePath(QStringLiteral("notes.txt"))};
    QVERIFY(!paths.at(0).isEmpty() && !paths.at(1).isEmpty());
    QVERIFY(writeFile(paths.at(2), QByteArrayLiteral("GIF89a")));
    QVERIFY(writeFile(paths.at(3), QByteArrayLiteral("words")));
    AirPhotoEdits edits(files->filePath(QStringLiteral("images")));
    auto* const list = new OutgoingFileList(paths, window.get(), &edits);
    list->setGeometry(0, 0, 380, 300);
    list->show();
    const QVector<QWidget*> controls = list->editControls();
    QCOMPARE(controls.size(), 2);
    QCOMPARE(controls.at(0)->objectName(), QStringLiteral("filePhotoEdit"));
    QCOMPARE(controls.at(0)->toolTip(), QStringLiteral("Edit photo"));
    QCOMPARE(controls.at(0)->accessibleName(), QStringLiteral("Edit photo sea.jpg"));
    QCOMPARE(controls.at(1)->accessibleName(), QStringLiteral("Edit photo map.png"));
    QCOMPARE(list->paths(), paths);
    // Without edits, the list is as it was: no Edit photo.
    auto* const plain = new OutgoingFileList(paths, window.get());
    QVERIFY(plain->editControls().isEmpty());
    QVERIFY(!plain->findChild<QAbstractButton*>(QStringLiteral("filePhotoEdit")));

    const QString video = files->filePath(QStringLiteral("sea.mp4"));
    QVERIFY(writeFile(video, QByteArray(2500, 'v')));
    auto* const album = new OutgoingAlbum({paths.at(0), video, paths.at(1)}, window.get(), &edits);
    album->setGeometry(0, 320, 380, 300);
    album->show();
    QCOMPARE(album->editControls().size(), 2);
    QCOMPARE(album->editControls().at(0)->accessibleName(), QStringLiteral("Edit photo sea.jpg"));
    QCOMPARE(album->editControls().at(1)->accessibleName(), QStringLiteral("Edit photo map.png"));
    // In the top start corner, opposite the control that removes it.
    QCoreApplication::processEvents();
    const QWidget* const mark = album->editControls().at(0);
    QVERIFY(mark->x() < OutgoingAlbum::tileSide / 2);
    QVERIFY(mark->y() < OutgoingAlbum::tileSide / 2);
}

/**
 * The edit goes in the photo's place, under the photo's name as a JPEG, with the size said; the photo chosen is
 * never written. Edit photo again opens the photo chosen at that edit; Set back and Done give the photo chosen back
 * and remove the edit; what was written and did not go is removed with the dialog, and what went stays.
 */
void TestAirPhotoEditor::anEditTakesThePhotosPlaceAndThePhotoChosenStays()
{
    const QString chosen = photo(QStringLiteral("IMG_0042.jpg"), QSize(400, 300));
    QVERIFY(!chosen.isEmpty());
    const QByteArray chosenBytes = readFile(chosen);
    const QString images = files->filePath(QStringLiteral("images"));
    auto* const edits = new AirPhotoEdits(images);
    auto* const list = new OutgoingFileList({chosen}, window.get(), edits);
    edits->setParent(list);
    list->setGeometry(0, 0, 380, 100);
    list->show();
    QSignalSpy changed(list, &OutgoingFileList::changed);
    auto* const edit = qobject_cast<QAbstractButton*>(list->editControls().value(0));
    QVERIFY(edit);

    AirPhotoEditor* editor = openFrom(edit);
    QVERIFY(editor);
    QVERIFY(edits->busy());
    QCOMPARE(editor->edit(), Edit());
    editor->choose(Ratio::Square);
    editor->done();
    QVERIFY(!edits->busy());
    QCOMPARE(changed.count(), 1);
    const QString first = list->paths().value(0);
    QVERIFY(first != chosen);
    QCOMPARE(QFileInfo(first).fileName(), QStringLiteral("IMG_0042.jpg"));
    QVERIFY(QFileInfo(first).absolutePath().startsWith(QDir(images).absolutePath()));
    QCOMPARE(edits->originalOf(first), chosen);
    // KHANDAQ (13.12.2026): a reader that goes at once: one kept to the end held the file open,
    // and Windows removes no file that is open, so the edit below could not take its place.
    QCOMPARE(QImageReader(first).size(), QSize(300, 300));
    QVERIFY(Air::Photo::jpegIsClean(readFile(first)));
    QCOMPARE(readFile(chosen), chosenBytes);
    // The line says the edit's size.
    bool saysSize = false;
    for (QLabel* const label : list->findChildren<QLabel*>()) {
        saysSize = saysSize
                   || label->text() == AirStrings::byteSizeText(QFileInfo(first).size(), Translator::locale());
    }
    QVERIFY(saysSize);
    QVERIFY(list->spokenText().contains(QStringLiteral("IMG_0042.jpg")));

    // Again: the photo chosen at that edit; a turn more writes a new edit and removes the one before.
    editor = openFrom(edit);
    QVERIFY(editor);
    QCOMPARE(editor->edit().ratio, Ratio::Square);
    QCOMPARE(editor->edit().crop, QRect(50, 0, 300, 300));
    editor->rotate();
    editor->done();
    const QString second = list->paths().value(0);
    QVERIFY(second != first);
    QVERIFY(!QFileInfo::exists(first));
    QVERIFY(!QFileInfo::exists(QFileInfo(first).absolutePath()));
    const QImage turned(second);
    QCOMPARE(turned.size(), QSize(300, 300));
    // The square of the middle, turned to the left: green at the top left, red at the bottom left.
    QVERIFY(near(turned.pixel(20, 20), green, 40));
    QVERIFY(near(turned.pixel(20, 280), red, 40));

    // Cancel changes nothing.
    editor = openFrom(edit);
    editor->setBack();
    editor->cancel();
    QCOMPARE(list->paths().value(0), second);
    QVERIFY(QFileInfo::exists(second));

    // Set back and Done: the photo chosen goes again, and the edit is removed.
    editor = openFrom(edit);
    editor->setBack();
    editor->done();
    QCOMPARE(list->paths(), QStringList{chosen});
    QVERIFY(!QFileInfo::exists(second));
    QCOMPARE(readFile(chosen), chosenBytes);

    // An edit that did not go is removed with the dialog; one that went stays.
    editor = openFrom(edit);
    editor->choose(Ratio::Square);
    editor->done();
    const QString left = list->paths().value(0);
    QVERIFY(QFileInfo::exists(left));
    editor = openFrom(edit);
    editor->choose(Ratio::SixteenNine);
    editor->done();
    const QString went = list->paths().value(0);
    edits->keep({went});
    QVERIFY(QFileInfo::exists(went));
    QVERIFY(!QFileInfo::exists(left));
    editor = openFrom(edit);
    editor->choose(Ratio::NineSixteen);
    editor->done();
    const QString notSent = list->paths().value(0);
    delete list;
    QVERIFY(QFileInfo::exists(went));
    QVERIFY(!QFileInfo::exists(notSent));
    QCOMPARE(readFile(chosen), chosenBytes);
}

/** A photo that does not read says "Couldn't edit photo" and changes nothing, in Crop and rotate or Draw and write. */
void TestAirPhotoEditor::aPhotoThatCannotBeReadSaysSo()
{
    const QString fake = files->filePath(QStringLiteral("not a photo.png"));
    QVERIFY(writeFile(fake, QByteArrayLiteral("text, not pixels")));
    AirPhotoEdits edits(files->filePath(QStringLiteral("images")));
    auto* const list = new OutgoingFileList({fake}, window.get(), &edits);
    list->show();
    auto* const edit = qobject_cast<QAbstractButton*>(list->editControls().value(0));
    QVERIFY(edit);
    for (const bool drawing : {false, true}) {
        click(edit);
        QMenu* const menu = editMenu();
        QVERIFY(menu);
        if (drawing) {
            QTest::keyClick(menu, Qt::Key_Down);
        }
        QSignalSpy busy(&edits, &AirPhotoEdits::busyChanged);
        keyOnMenu(menu, Qt::Key_Return, edit);
        QTRY_VERIFY(!edits.busy());
        // It was read, and said it.
        QVERIFY(busy.count() >= 2);
        QVERIFY(!editorIn(window.get()));
        QVERIFY(!markupIn(window.get()));
        AirToast* const toast = window->findChild<AirToast*>();
        QVERIFY(toast);
        QCOMPARE(toast->text(), QStringLiteral("Couldn't edit photo"));
        QCOMPARE(toast->text(), AirStrings::text(AirText::PhotoEditFailed));
        QCOMPARE(list->paths(), QStringList{fake});
        QVERIFY(!QFileInfo::exists(files->filePath(QStringLiteral("images"))));
        delete toast;
    }
}

/**
 * A Display P3 photo edited in the dialog goes with its profile and its own pixels (the contract of a photo's
 * metadata, MEDIA-METADATA: the colour profile stays, the rest goes).
 */
void TestAirPhotoEditor::aDisplayP3PhotoGoesWithItsProfile()
{
#if QT_VERSION < QT_VERSION_CHECK(5, 14, 0)
    QSKIP("No colour spaces in this Qt");
#else
    QImage picture(400, 300, QImage::Format_RGB32);
    picture.fill(qRgb(200, 40, 40));
    picture.setColorSpace(QColorSpace(QColorSpace::DisplayP3));
    const QString chosen = files->filePath(QStringLiteral("p3.png"));
    QVERIFY(picture.save(chosen));
    if (!readFile(chosen).contains("iCCP")) {
        QSKIP("This Qt writes no iCCP into a PNG");
    }
    AirPhotoEdits edits(files->filePath(QStringLiteral("images")));
    auto* const list = new OutgoingFileList({chosen}, window.get(), &edits);
    list->show();
    AirPhotoEditor* const editor = openFrom(qobject_cast<QAbstractButton*>(list->editControls().value(0)));
    QVERIFY(editor);
    editor->choose(Ratio::Square);
    editor->done();
    const QString went = list->paths().value(0);
    QVERIFY(went != chosen);
    const QImage sent(went);
    QCOMPARE(sent.size(), QSize(300, 300));
    QCOMPARE(sent.colorSpace(), QColorSpace(QColorSpace::DisplayP3));
    QVERIFY(near(sent.pixel(150, 150), qRgb(200, 40, 40), 8));
    const QByteArray bytes = readFile(went);
    QVERIFY(!bytes.contains("Exif"));
#endif
}

/**
 * In the dialog before files go, Tab reaches Edit photo before the buttons and Enter opens the editor; Esc closes the
 * editor alone, the focus back on Edit photo.
 */
void TestAirPhotoEditor::theDialogsKeyboardReachesEditAndTheEditorKeepsIt()
{
    const QString chosen = photo(QStringLiteral("dunes.png"), QSize(200, 120));
    auto* const edits = new AirPhotoEdits(files->filePath(QStringLiteral("images")));
    auto* const list = new OutgoingFileList({chosen}, nullptr, edits);
    edits->setParent(list);
    bool sent = false;
    AirDialog* const dialog = AirDialog::confirm(window.get(), QStringLiteral("Send 1 file?"), QString(),
                                                 QStringLiteral("Send"), AirDialog::Verb::Ink, [&sent] { sent = true; });
    QVERIFY(dialog);
    dialog->setContent(list);
    for (QWidget* const control : list->editControls()) {
        dialog->addFocusable(control);
    }
    QAbstractButton* const edit = qobject_cast<QAbstractButton*>(list->editControls().value(0));
    QVERIFY(dialog->findChild<QWidget*>(QStringLiteral("dialogConfirm"))->hasFocus());
    QTest::keyClick(QApplication::focusWidget(), Qt::Key_Tab);
    QVERIFY(edit->hasFocus());
    QTest::keyClick(edit, Qt::Key_Tab);
    QCOMPARE(QApplication::focusWidget()->objectName(), QStringLiteral("dialogCancel"));
    QTest::keyClick(QApplication::focusWidget(), Qt::Key_Backtab);
    QVERIFY(edit->hasFocus());
    QTest::keyClick(edit, Qt::Key_Return);
    // Edit photo's menu, Crop and rotate first and active: Enter takes it.
    QMenu* const menu = editMenu();
    QVERIFY(menu);
    QVERIFY(menu->activeAction());
    QCOMPARE(menu->activeAction()->objectName(), QStringLiteral("photoEditCrop"));
    keyOnMenu(menu, Qt::Key_Return, edit);
    QTRY_VERIFY_WITH_TIMEOUT(editorIn(window.get()), 5000);
    AirPhotoEditor* const editor = editorIn(window.get());
    // Above the dialog, and the keyboard with it.
    QVERIFY(editor->canvas()->hasFocus());
    QStringList seen;
    for (int i = 0; i < 12; ++i) {
        QWidget* const focused = QApplication::focusWidget();
        QVERIFY(editor->isAncestorOf(focused));
        seen.append(focused->objectName());
        QTest::keyClick(focused, Qt::Key_Tab);
    }
    QVERIFY(!seen.contains(QStringLiteral("dialogConfirm")));
    QTest::keyClick(QApplication::focusWidget(), Qt::Key_Escape);
    QVERIFY(!editorIn(window.get()));
    QVERIFY(dialog->isVisible());
    QVERIFY(!sent);
    QVERIFY(edit->hasFocus());
    QCOMPARE(list->paths(), QStringList{chosen});

    // Draw and write the same way: Down, Enter; it keeps the keyboard; Esc gives it back to Edit photo.
    QTest::keyClick(edit, Qt::Key_Return);
    QMenu* const again = editMenu();
    QVERIFY(again);
    QTest::keyClick(again, Qt::Key_Down);
    QCOMPARE(again->activeAction()->objectName(), QStringLiteral("photoEditMarkup"));
    keyOnMenu(again, Qt::Key_Return, edit);
    QTRY_VERIFY_WITH_TIMEOUT(markupIn(window.get()), 5000);
    AirPhotoMarkupEditor* const marking = markupIn(window.get());
    QVERIFY(marking->canvas()->hasFocus());
    for (int i = 0; i < 12; ++i) {
        QWidget* const focused = QApplication::focusWidget();
        QVERIFY(marking->isAncestorOf(focused));
        QTest::keyClick(focused, Qt::Key_Tab);
    }
    QTest::keyClick(QApplication::focusWidget(), Qt::Key_Escape);
    QVERIFY(!markupIn(window.get()));
    QVERIFY(dialog->isVisible());
    QVERIFY(!sent);
    QVERIFY(edit->hasFocus());
    QCOMPARE(list->paths(), QStringList{chosen});
    dialog->cancel();
}

/**
 * Through the form's own dialog: Send sends the edit in the photo's place (and the form's folder holds it), Cancel of
 * the dialog sends nothing and removes the edit, Add more keeps the edit listed.
 */
void TestAirPhotoEditor::sendSendsTheEditAndWhatDidNotGoIsRemoved()
{
    setupForm();
    const QString chosen = photo(QStringLiteral("garden.jpg"), QSize(400, 300));
    const QString notes = files->filePath(QStringLiteral("notes.txt"));
    QVERIFY(writeFile(notes, QByteArrayLiteral("words")));
    const QByteArray chosenBytes = readFile(chosen);
    const QDir sentFolder(form->mediaFolder());

    form->offer({chosen, notes});
    AirDialog* dialog = dialogIn(form.get());
    QVERIFY(dialog);
    AirPhotoEditor* editor = openFrom(dialog->findChild<QAbstractButton*>(QStringLiteral("filePhotoEdit")));
    QVERIFY(editor);
    editor->choose(Ratio::Square);
    editor->done();
    const QString edited = dialog->findChild<OutgoingFileList*>()->paths().value(0);
    QVERIFY(QFileInfo(edited).absolutePath().startsWith(QDir(form->editsFolder()).absolutePath()));
    click(dialog->findChild<AirButton*>(QStringLiteral("dialogConfirm")));
    QTRY_VERIFY(!dialogIn(form.get()));
    // Send makes the clean copy of the edit (MEDIA-METADATA.md, the last step before it goes), off the window's thread.
    QTRY_COMPARE(form->sends, 1);
    QCOMPARE(form->sent.size(), 2);
    const QString went = form->sent.at(0);
    QCOMPARE(form->sent.at(1), notes);
    QVERIFY2(QRegularExpression(QStringLiteral("^photo_[0-9a-f]{8}\\.jpg$")).match(QFileInfo(went).fileName()).hasMatch(),
             qPrintable(went));
    QCOMPARE(QFileInfo(went).absolutePath(), sentFolder.absolutePath());
    QCOMPARE(QImageReader(went).size(), QSize(300, 300));
    QVERIFY(Air::MediaClean::isClean(readFile(went)));
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
    // The edit stays for the copy it was read for; the photo chosen is never written.
    QVERIFY(QFileInfo::exists(edited));
    QCOMPARE(readFile(chosen), chosenBytes);

    // Cancel of the dialog: nothing goes, the edit is removed.
    form->offer({chosen});
    dialog = dialogIn(form.get());
    editor = openFrom(dialog->findChild<QAbstractButton*>(QStringLiteral("filePhotoEdit")));
    editor->rotate();
    editor->done();
    const QString cancelled = dialog->findChild<OutgoingFileList*>()->paths().value(0);
    QVERIFY(QFileInfo::exists(cancelled));
    click(dialog->findChild<AirButton*>(QStringLiteral("dialogCancel")));
    QTRY_VERIFY(!dialogIn(form.get()));
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
    QTest::qWait(100);
    QCOMPARE(form->sends, 1);
    QVERIFY(!QFileInfo::exists(cancelled));
    QVERIFY(QFileInfo::exists(edited));
    QCOMPARE(readFile(chosen), chosenBytes);

    // Send as a file: the edit itself, as it is (it holds nothing of the photo's metadata).
    form->offer({chosen});
    dialog = dialogIn(form.get());
    editor = openFrom(dialog->findChild<QAbstractButton*>(QStringLiteral("filePhotoEdit")));
    editor->choose(Ratio::FourThree);
    editor->rotate();
    editor->done();
    const QString asItIs = dialog->findChild<OutgoingFileList*>()->paths().value(0);
    AirButton* asFile = nullptr;
    for (AirButton* const button : dialog->findChildren<AirButton*>()) {
        if (button->text() == AirStrings::text(AirText::MediaSendAsFile)) {
            asFile = button;
        }
    }
    QVERIFY(asFile);
    click(asFile);
    QTRY_COMPARE(form->sends, 2);
    QCOMPARE(form->sent, QStringList{asItIs});
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
    QVERIFY(QFileInfo::exists(asItIs));
    QCOMPARE(QImageReader(asItIs).size(), QSize(300, 400));
}

/** An album sends the clean copies of its photos cropped and drawn on in their places, its order kept. */
void TestAirPhotoEditor::anAlbumSendsItsEditInItsPlace()
{
    setupForm();
    const QStringList chosen{photo(QStringLiteral("one.jpg"), QSize(400, 300)),
                             photo(QStringLiteral("two.png"), QSize(300, 400)),
                             photo(QStringLiteral("three.jpg"), QSize(600, 600))};
    form->offer(chosen);
    AirDialog* const dialog = dialogIn(form.get());
    QVERIFY(dialog);
    auto* const album = dialog->findChild<OutgoingAlbum*>();
    QVERIFY(album);
    QCOMPARE(album->editControls().size(), 3);
    AirPhotoEditor* const editor = openFrom(qobject_cast<QAbstractButton*>(album->editControls().at(1)));
    QVERIFY(editor);
    editor->choose(Ratio::Square);
    editor->done();
    QCOMPARE(album->paths().at(0), chosen.at(0));
    QCOMPARE(album->paths().at(2), chosen.at(2));
    QVERIFY(album->paths().at(1) != chosen.at(1));
    QCOMPARE(QFileInfo(album->paths().at(1)).fileName(), QStringLiteral("two.jpg"));
    QVERIFY(album->spokenText().contains(QStringLiteral("two.jpg")));
    // Drawn on in its square too.
    AirPhotoMarkupEditor* const marking = markFrom(qobject_cast<QAbstractButton*>(album->editControls().at(2)));
    QVERIFY(marking);
    // Black on the white quarter, as wide as a 150th of the photo: 4.
    marking->choose(Colour::Black);
    drawLine(marking, QPointF(320, 450), QPointF(580, 450));
    marking->done();
    QVERIFY(album->paths().at(2) != chosen.at(2));
    QCOMPARE(QFileInfo(album->paths().at(2)).fileName(), QStringLiteral("three.jpg"));
    click(dialog->findChild<AirButton*>(QStringLiteral("dialogConfirm")));
    QTRY_VERIFY(!dialogIn(form.get()));
    QTRY_COMPARE(form->sends, 1);
    QCOMPARE(form->sent.size(), 3);
    // Each a clean copy, in the order of the squares: the edit's is the square one.
    QCOMPARE(QImageReader(form->sent.at(0)).size(), QSize(400, 300));
    QCOMPARE(QImageReader(form->sent.at(1)).size(), QSize(300, 300));
    QCOMPARE(QImageReader(form->sent.at(2)).size(), QSize(600, 600));
    QVERIFY(qGray(QImage(form->sent.at(2)).pixel(450, 450)) < 80);
    QVERIFY(qGray(QImage(form->sent.at(2)).pixel(450, 500)) > 220);
    for (const QString& went : form->sent) {
        QVERIFY2(QFileInfo(went).fileName().startsWith(QStringLiteral("photo_")), qPrintable(went));
    }
}

/**
 * Edit photo opens a menu, as on the phones: Crop and rotate, then Draw and write, in our words, the first active; Esc
 * closes it with nothing opened.
 */
void TestAirPhotoEditor::editPhotoOffersBothEditors()
{
    const QString chosen = photo(QStringLiteral("menu.jpg"), QSize(200, 150));
    AirPhotoEdits edits(files->filePath(QStringLiteral("images")));
    auto* const list = new OutgoingFileList({chosen}, window.get(), &edits);
    list->setGeometry(0, 0, 380, 100);
    list->show();
    auto* const edit = qobject_cast<QAbstractButton*>(list->editControls().value(0));
    QVERIFY(edit);
    click(edit);
    QMenu* const menu = editMenu();
    QVERIFY(menu);
    QStringList words;
    QStringList names;
    for (QAction* const action : menu->actions()) {
        words.append(action->text());
        names.append(action->objectName());
    }
    QCOMPARE(words, (QStringList{QStringLiteral("Crop and rotate"), QStringLiteral("Draw and write")}));
    QCOMPARE(words, (QStringList{AirStrings::text(AirText::PhotoCropTitle),
                                 AirStrings::text(AirText::PhotoMarkupTitle)}));
    QCOMPARE(names, (QStringList{QStringLiteral("photoEditCrop"), QStringLiteral("photoEditMarkup")}));
    QCOMPARE(menu->activeAction(), menu->actions().at(0));
    // Under the button.
    QVERIFY(menu->geometry().top() >= edit->mapToGlobal(edit->rect().bottomLeft()).y());
    keyOnMenu(menu, Qt::Key_Escape, edit);
    QTRY_VERIFY(!QApplication::activePopupWidget());
    QVERIFY(!edits.busy());
    QVERIFY(!editorIn(window.get()));
    QVERIFY(!markupIn(window.get()));
    // Not a second one while an edit is open.
    AirPhotoMarkupEditor* const marking = markFrom(edit);
    QVERIFY(marking);
    QVERIFY(!edits.chooseEdit(edit, chosen, [](const QString&) {}));
    QVERIFY(!edits.edit(edit, chosen, [](const QString&) {}));
    QVERIFY(!edits.mark(edit, chosen, [](const QString&) {}));
    marking->cancel();
    QVERIFY(!edits.busy());
}

/**
 * Draw and write covers the window it opens over: Cancel, Draw and write and Done on top, the six colours, Text and
 * Undo under the photo, every word ours; white is chosen, Undo is off while nothing is drawn, the keyboard is on the
 * photo, and Tab goes round the editor.
 */
void TestAirPhotoEditor::theMarkupEditorSaysOurWordsAndCoversTheWindow()
{
    auto* const anchor = new QWidget(window.get());
    anchor->setFocusPolicy(Qt::StrongFocus);
    anchor->show();
    anchor->setFocus();
    const QPointer<AirPhotoMarkupEditor> editor =
        AirPhotoMarkupEditor::open(anchor, quarters(QSize(400, 300)), [](const QImage&) {});
    QVERIFY(editor);
    QCOMPARE(editor->geometry(), window->rect());
    window->resize(1100, 760);
    QCoreApplication::processEvents();
    QCOMPARE(editor->geometry(), window->rect());
    QCOMPARE(editor->findChild<QLabel*>(QStringLiteral("photoMarkupTitle"))->text(), QStringLiteral("Draw and write"));
    QCOMPARE(editor->accessibleName(), QStringLiteral("Draw and write"));
    QCOMPARE(buttonIn(editor, "photoMarkupCancel")->text(), QStringLiteral("Cancel"));
    QCOMPARE(buttonIn(editor, "photoMarkupDone")->text(), QStringLiteral("Done"));
    QCOMPARE(buttonIn(editor, "photoMarkupText")->text(), QStringLiteral("Text"));
    QCOMPARE(buttonIn(editor, "photoMarkupUndo")->text(), QStringLiteral("Undo"));
    QCOMPARE(editor->canvas()->accessibleName(), QStringLiteral("Photo"));
    QStringList colours;
    for (int i = 1; i <= 6; ++i) {
        QAbstractButton* const swatch = buttonIn(editor, qPrintable(QStringLiteral("photoColour%1").arg(i)));
        QVERIFY(swatch);
        QVERIFY(swatch->isCheckable());
        QCOMPARE(swatch->isChecked(), i == 1);
        QCOMPARE(swatch->toolTip(), swatch->accessibleName());
        colours.append(swatch->accessibleName());
    }
    QCOMPARE(colours, (QStringList{QStringLiteral("White"), QStringLiteral("Black"), QStringLiteral("Red"),
                                   QStringLiteral("Yellow"), QStringLiteral("Green"), QStringLiteral("Blue")}));
    QCOMPARE(editor->colour(), Colour::White);
    QVERIFY(!buttonIn(editor, "photoMarkupUndo")->isEnabled());
    QVERIFY(editor->marks().isEmpty());
    QVERIFY(editor->canvas()->hasFocus());
    // The photo fitted into its view, its corners where the picture's are.
    const QPointF topLeft = editor->onScreen(QPointF(0, 0));
    const QPointF bottomRight = editor->onScreen(QPointF(400, 300));
    QVERIFY(editor->canvas()->rect().contains(topLeft.toPoint()));
    QVERIFY(editor->canvas()->rect().contains(bottomRight.toPoint() - QPoint(1, 1)));
    QVERIFY(qAbs((bottomRight.x() - topLeft.x()) * 3 - (bottomRight.y() - topLeft.y()) * 4) <= 4);

    QStringList round;
    for (int i = 0; i < 10; ++i) {
        QWidget* const focused = QApplication::focusWidget();
        QVERIFY(focused);
        QVERIFY2(editor->isAncestorOf(focused), qPrintable(focused->objectName()));
        round.append(focused->objectName());
        QTest::keyClick(focused, Qt::Key_Tab);
    }
    // Undo is off: Tab passes it.
    QCOMPARE(round, (QStringList{QStringLiteral("photoMarkupCanvas"), QStringLiteral("photoColour1"),
                                 QStringLiteral("photoColour2"), QStringLiteral("photoColour3"),
                                 QStringLiteral("photoColour4"), QStringLiteral("photoColour5"),
                                 QStringLiteral("photoColour6"), QStringLiteral("photoMarkupText"),
                                 QStringLiteral("photoMarkupCancel"), QStringLiteral("photoMarkupDone")}));
    // Round again, and back.
    QVERIFY(editor->canvas()->hasFocus());
    QTest::keyClick(QApplication::focusWidget(), Qt::Key_Backtab);
    QVERIFY(buttonIn(editor, "photoMarkupDone")->hasFocus());
    editor->cancel();
    QVERIFY(anchor->hasFocus());
}

/**
 * A drag on the photo draws a line in the colour chosen, as wide as a 150th of the photo, through the points the
 * pointer went; a click a dot; a press beside the photo nothing. Undo and Ctrl+Z (Command+Z) take the last back; Undo
 * goes off with the last, the focus on the photo then.
 */
void TestAirPhotoEditor::theMouseDrawsAndUndoTakesItBack()
{
    const QPointer<AirPhotoMarkupEditor> editor =
        AirPhotoMarkupEditor::open(window.get(), quarters(QSize(1200, 900)), [](const QImage&) {});
    QVERIFY(editor);
    QWidget* const view = editor->canvas();
    // A pixel of the screen, in the picture's.
    const qreal pixel = 1200.0 / (editor->onScreen(QPointF(1200, 0)).x() - editor->onScreen(QPointF(0, 0)).x());
    drawLine(editor, QPointF(100, 600), QPointF(1100, 600));
    QCOMPARE(editor->marks().size(), 1);
    const Mark line = editor->marks().at(0);
    QCOMPARE(line.kind, Mark::Kind::Line);
    QCOMPARE(line.colour, Markup::rgbOf(Colour::White));
    QCOMPARE(line.width, 8.0);
    // The press and the four moves of the drag.
    QCOMPARE(line.points.size(), 5);
    QVERIFY2(QLineF(line.points.first(), QPointF(100, 600)).length() <= pixel, qPrintable(QString::number(pixel)));
    QVERIFY(QLineF(line.points.last(), QPointF(1100, 600)).length() <= pixel);
    QVERIFY(buttonIn(editor, "photoMarkupUndo")->isEnabled());

    QAbstractButton* const redSwatch = buttonIn(editor, "photoColour3");
    click(redSwatch);
    QCOMPARE(editor->colour(), Colour::Red);
    QVERIFY(redSwatch->isChecked());
    QVERIFY(!buttonIn(editor, "photoColour1")->isChecked());
    QTest::mouseClick(view, Qt::LeftButton, Qt::NoModifier, editor->onScreen(QPointF(600, 300)).toPoint());
    QCOMPARE(editor->marks().size(), 2);
    QCOMPARE(editor->marks().at(1).points.size(), 1);
    QCOMPARE(editor->marks().at(1).colour, Markup::rgbOf(Colour::Red));
    // Beside the photo, and with another button: nothing.
    QTest::mouseClick(view, Qt::LeftButton, Qt::NoModifier, QPoint(2, 2));
    QTest::mouseClick(view, Qt::RightButton, Qt::NoModifier, editor->onScreen(QPointF(600, 300)).toPoint());
    QCOMPARE(editor->marks().size(), 2);

    click(buttonIn(editor, "photoMarkupUndo"));
    QCOMPARE(editor->marks().size(), 1);
    QCOMPARE(editor->marks().at(0).colour, Markup::rgbOf(Colour::White));
    QTest::keyClick(view, Qt::Key_Z, Qt::ControlModifier);
    QVERIFY(editor->marks().isEmpty());
    QAbstractButton* const undo = buttonIn(editor, "photoMarkupUndo");
    QVERIFY(!undo->isEnabled());
    // Nothing to take back: nothing happens.
    QTest::keyClick(view, Qt::Key_Z, Qt::ControlModifier);
    QVERIFY(editor->marks().isEmpty());

    drawLine(editor, QPointF(100, 100), QPointF(300, 300));
    undo->setFocus(Qt::TabFocusReason);
    QTest::keyClick(undo, Qt::Key_Return);
    QVERIFY(editor->marks().isEmpty());
    QVERIFY(!undo->isEnabled());
    QVERIFY(view->hasFocus());
    QVERIFY(editor->isVisible());
    editor->cancel();
}

/**
 * Text asks for the words (Add text, Type the words, OK off while there are none) and puts them in the middle of the
 * photo in the colour chosen, a 16th of the photo high; Cancel puts none, more than 120 characters are not taken. Words
 * are dragged by the mouse without drawing; the arrows move the words put or moved last, a hundredth of the photo's
 * shorter side, Shift ten, never off the photo.
 */
void TestAirPhotoEditor::wordsAreAskedForAndMoved()
{
    const QPointer<AirPhotoMarkupEditor> editor =
        AirPhotoMarkupEditor::open(window.get(), quarters(QSize(1200, 900)), [](const QImage&) {});
    QVERIFY(editor);
    QWidget* const view = editor->canvas();
    click(buttonIn(editor, "photoColour4"));
    click(buttonIn(editor, "photoMarkupText"));
    QPointer<AirDialog> asking = addTextIn(window.get());
    QVERIFY(asking);
    QCOMPARE(asking->accessibleName(), QStringLiteral("Add text"));
    auto* const field = asking->findChild<AirTextField*>(QStringLiteral("photoMarkupTextField"));
    QVERIFY(field);
    QVERIFY(field->edit()->hasFocus());
    auto* const ok = asking->findChild<AirButton*>(QStringLiteral("dialogConfirm"));
    QCOMPARE(ok->text(), QStringLiteral("OK"));
    QCOMPARE(asking->findChild<AirButton*>(QStringLiteral("dialogCancel"))->text(), QStringLiteral("Cancel"));
    QVERIFY(!ok->isEnabled());
    // A second press of Text while it asks opens no second question.
    editor->askForText();
    QCOMPARE(window->findChildren<AirDialog*>(QStringLiteral("photoMarkupAddText")).size(), 1);
    QTest::keyClicks(field->edit(), QStringLiteral("   "));
    QVERIFY(!ok->isEnabled());
    QTest::keyClicks(field->edit(), QStringLiteral("Salam"));
    QVERIFY(ok->isEnabled());
    QTest::keyClick(field->edit(), Qt::Key_Return);
    QTRY_VERIFY(!asking || !asking->isVisible());
    QCOMPARE(editor->marks().size(), 1);
    const Mark words = editor->marks().at(0);
    QCOMPARE(words.kind, Mark::Kind::Words);
    QCOMPARE(words.text, QStringLiteral("Salam"));
    QCOMPARE(words.colour, Markup::rgbOf(Colour::Yellow));
    QCOMPARE(words.size, 75.0);
    QCOMPARE(words.at, QPointF(600, 450));
    QVERIFY(editor->isAncestorOf(QApplication::focusWidget()));

    // Dragged by the mouse: they move, and no line is drawn.
    const qreal pixel = 1200.0 / (editor->onScreen(QPointF(1200, 0)).x() - editor->onScreen(QPointF(0, 0)).x());
    const QPoint middle = editor->onScreen(QPointF(600, 450)).toPoint();
    drag(view, middle, QPoint(60, 30));
    QCOMPARE(editor->marks().size(), 1);
    const QPointF dragged = editor->marks().at(0).at;
    QVERIFY2(qAbs(dragged.x() - (600 + 60 * pixel)) <= 2 * pixel && qAbs(dragged.y() - (450 + 30 * pixel)) <= 2 * pixel,
             qPrintable(QStringLiteral("%1,%2").arg(dragged.x()).arg(dragged.y())));
    // The arrows: a step is 9 here.
    view->setFocus(Qt::TabFocusReason);
    QTest::keyClick(view, Qt::Key_Right);
    QCOMPARE(editor->marks().at(0).at, dragged + QPointF(9, 0));
    QTest::keyClick(view, Qt::Key_Up, Qt::ShiftModifier);
    QCOMPARE(editor->marks().at(0).at, dragged + QPointF(9, -90));
    for (int i = 0; i < 20; ++i) {
        QTest::keyClick(view, Qt::Key_Left, Qt::ShiftModifier);
    }
    QCOMPARE(editor->marks().at(0).at.x(), 0.0);
    QVERIFY(editor->isVisible());

    // Cancel of Add text puts nothing.
    click(buttonIn(editor, "photoMarkupText"));
    asking = addTextIn(window.get());
    QVERIFY(asking);
    QTest::keyClicks(asking->findChild<AirTextField*>()->edit(), QStringLiteral("more"));
    click(asking->findChild<AirButton*>(QStringLiteral("dialogCancel")));
    QTRY_VERIFY(!asking || !asking->isVisible());
    QCOMPARE(editor->marks().size(), 1);

    // At most 120 characters; the words put last are the ones the arrows move.
    click(buttonIn(editor, "photoColour2"));
    click(buttonIn(editor, "photoMarkupText"));
    asking = addTextIn(window.get());
    QVERIFY(asking);
    AirTextField* const longField = asking->findChild<AirTextField*>();
    QTest::keyClicks(longField->edit(), QString(130, QLatin1Char('w')));
    QCOMPARE(longField->text().size(), Markup::mostTextChars);
    click(asking->findChild<AirButton*>(QStringLiteral("dialogConfirm")));
    QTRY_VERIFY(!asking || !asking->isVisible());
    QCOMPARE(editor->marks().size(), 2);
    QCOMPARE(editor->marks().at(1).text, QString(120, QLatin1Char('w')));
    QCOMPARE(editor->marks().at(1).colour, Markup::rgbOf(Colour::Black));
    view->setFocus(Qt::TabFocusReason);
    QTest::keyClick(view, Qt::Key_Down);
    QCOMPARE(editor->marks().at(1).at, QPointF(600, 459));
    QCOMPARE(editor->marks().at(0).at.x(), 0.0);
    // Undo takes the last words back; the arrows move the ones before then.
    editor->undo();
    QTest::keyClick(view, Qt::Key_Right);
    QCOMPARE(editor->marks().at(0).at.x(), 9.0);
    editor->cancel();
}

/**
 * Esc closes with nothing done and the focus back; Done with nothing drawn closes with nothing either (Android); Enter
 * is Done, and Done hands over a copy of the photo with what was drawn on it.
 */
void TestAirPhotoEditor::markupEscapeCancelsAndEnterIsDone()
{
    auto* const anchor = new QWidget(window.get());
    anchor->setFocusPolicy(Qt::StrongFocus);
    anchor->show();
    anchor->setFocus();
    int done = 0;
    QImage made;
    const QImage picture = quarters(QSize(1200, 900));
    const auto whenDone = [&done, &made](const QImage& drawn) {
        ++done;
        made = drawn;
    };
    QPointer<AirPhotoMarkupEditor> editor = AirPhotoMarkupEditor::open(anchor, picture, whenDone);
    QSignalSpy finished(editor.data(), &AirPhotoMarkupEditor::finished);
    drawLine(editor, QPointF(100, 600), QPointF(1100, 600));
    QTest::keyClick(editor->canvas(), Qt::Key_Escape);
    QCOMPARE(finished.count(), 1);
    QCOMPARE(finished.at(0).at(0).toBool(), false);
    QCOMPARE(done, 0);
    QVERIFY(anchor->hasFocus());
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
    QVERIFY(!editor);

    editor = AirPhotoMarkupEditor::open(anchor, picture, whenDone);
    QSignalSpy nothing(editor.data(), &AirPhotoMarkupEditor::finished);
    QTest::keyClick(editor->canvas(), Qt::Key_Return);
    QCOMPARE(nothing.count(), 1);
    QCOMPARE(nothing.at(0).at(0).toBool(), false);
    QCOMPARE(done, 0);

    editor = AirPhotoMarkupEditor::open(anchor, picture, whenDone);
    click(buttonIn(editor, "photoColour3"));
    drawLine(editor, QPointF(100, 600), QPointF(1100, 600));
    editor->canvas()->setFocus();
    QTest::keyClick(editor->canvas(), Qt::Key_Return);
    QCOMPARE(done, 1);
    QCOMPARE(made.size(), QSize(1200, 900));
    const QRgb lineRed = Markup::rgbOf(Colour::Red);
    QVERIFY(near(made.pixel(300, 600), lineRed, 8));
    QVERIFY(near(made.pixel(900, 600), lineRed, 8));
    // Off the line, the photo as it was.
    QVERIFY(near(made.pixel(300, 680), blue, 8));
    QVERIFY(near(made.pixel(900, 300), green, 8));
    QVERIFY(near(picture.pixel(300, 600), blue, 0));

    // Enter on a control presses that control.
    editor = AirPhotoMarkupEditor::open(anchor, picture, whenDone);
    QAbstractButton* const black = buttonIn(editor, "photoColour2");
    black->setFocus(Qt::TabFocusReason);
    QTest::keyClick(black, Qt::Key_Return);
    QCOMPARE(editor->colour(), Colour::Black);
    QVERIFY(editor->isVisible());
    QTest::keyClick(black, Qt::Key_Escape);
    QCOMPARE(done, 1);
}

/**
 * Words are drawn in the middle of their point, bold, over a halo that stands out from their colour; their box, padded
 * by three tenths of their size, takes a press, the words put last first.
 */
void TestAirPhotoEditor::wordsAreDrawnWhereTheyStand()
{
    const QFont face = AirStyle::instance().font(AirTokens::TextRole::Body);
    QVERIFY(Markup::fontOf(face, 50).bold());
    QCOMPARE(Markup::fontOf(face, 50).pixelSize(), 50);
    const Mark words = Markup::words(Markup::rgbOf(Colour::Red), QStringLiteral("Salam"), QSize(800, 600));
    QCOMPARE(words.size, 50.0);
    const QPainterPath path = Markup::wordsPath(words, face);
    QVERIFY(!path.isEmpty());
    const QRectF outline = path.boundingRect();
    QVERIFY2(qAbs(outline.center().x() - 400) <= 4, qPrintable(QString::number(outline.center().x())));
    QVERIFY(outline.top() < 300 && outline.bottom() > 300);
    // Their middle up and down on the point, as Android puts the middle of their ascent and descent there.
    QVERIFY2(qAbs(outline.center().y() - 300) <= words.size * 0.2, qPrintable(QString::number(outline.center().y())));
    const QRectF box = Markup::boxOf(words, face);
    QCOMPARE(box.center(), QPointF(400, 300));
    QCOMPARE(box.height(), 50.0 + 2 * 15.0);
    QVERIFY(box.contains(outline));
    QVERIFY(box.width() > outline.width() + 2 * 15.0 - 8);
    Mark empty = words;
    empty.text.clear();
    QVERIFY(Markup::wordsPath(empty, face).isEmpty());
    QVERIFY(Markup::boxOf(empty, face).isNull());

    Mark later = words;
    later.at = QPointF(430, 300);
    const QVector<Mark> marks{words, Markup::line(Markup::rgbOf(Colour::Blue), QSize(800, 600), QPointF(400, 300)),
                              later};
    QCOMPARE(Markup::wordsAt(marks, QPointF(400, 300), face), 2);
    QCOMPARE(Markup::wordsAt(marks, QPointF(box.left() + 2, 300), face), 0);
    QCOMPARE(Markup::wordsAt(marks, QPointF(box.left() - 2, 300), face), -1);
    QCOMPARE(Markup::wordsAt(marks, QPointF(10, 10), face), -1);

    // On black: red words over a light halo, nothing past their box.
    QImage black(800, 600, QImage::Format_RGB32);
    black.fill(qRgb(0, 0, 0));
    const QImage drawn = Markup::drawn(black, {words}, face);
    int redPixels = 0;
    int haloPixels = 0;
    int outside = 0;
    const QRect probe = box.toAlignedRect().adjusted(-20, -20, 20, 20);
    for (int y = probe.top(); y <= probe.bottom(); ++y) {
        for (int x = probe.left(); x <= probe.right(); ++x) {
            const QRgb at = drawn.pixel(x, y);
            if (near(at, Markup::rgbOf(Colour::Red), 6)) {
                ++redPixels;
            } else if (qRed(at) > 120 && qGreen(at) > 120 && qBlue(at) > 120) {
                ++haloPixels;
            }
            if (!box.adjusted(-8, -8, 8, 8).contains(QPointF(x, y)) && at != qRgb(0, 0, 0)) {
                ++outside;
            }
        }
    }
    QVERIFY2(redPixels > 400, qPrintable(QString::number(redPixels)));
    QVERIFY2(haloPixels > 100, qPrintable(QString::number(haloPixels)));
    QCOMPARE(outside, 0);
    // White words on white: their halo is dark.
    QImage whiteGround(800, 600, QImage::Format_RGB32);
    whiteGround.fill(white);
    Mark whiteWords = words;
    whiteWords.colour = Markup::rgbOf(Colour::White);
    const QImage onWhite = Markup::drawn(whiteGround, {whiteWords}, face);
    int dark = 0;
    for (int y = probe.top(); y <= probe.bottom(); ++y) {
        for (int x = probe.left(); x <= probe.right(); ++x) {
            dark += qGray(onWhite.pixel(x, y)) < 120 ? 1 : 0;
        }
    }
    QVERIFY2(dark > 100, qPrintable(QString::number(dark)));
}

/**
 * Draw and write in the dialog: Done with nothing drawn changes nothing; a drawing goes in the photo's place under its
 * name, clean, with the lines in its pixels, the photo chosen never written. A crop then starts from the drawing and
 * Set back goes back to it; a drawing on a crop is drawn on its pixels and takes its place, and the drawing that crop
 * was made from goes. Cancel changes nothing; what did not go is removed with the dialog.
 */
void TestAirPhotoEditor::aDrawingTakesThePhotosPlaceAndACropStartsFromIt()
{
    const QString chosen = photo(QStringLiteral("IMG_0042.jpg"), QSize(1200, 900));
    QVERIFY(!chosen.isEmpty());
    const QByteArray chosenBytes = readFile(chosen);
    const QString images = files->filePath(QStringLiteral("images"));
    auto* const edits = new AirPhotoEdits(images);
    auto* const list = new OutgoingFileList({chosen}, window.get(), edits);
    edits->setParent(list);
    list->setGeometry(0, 0, 380, 100);
    list->show();
    QSignalSpy changed(list, &OutgoingFileList::changed);
    auto* const edit = qobject_cast<QAbstractButton*>(list->editControls().value(0));
    QVERIFY(edit);

    AirPhotoMarkupEditor* marking = markFrom(edit);
    QVERIFY(marking);
    QVERIFY(edits->busy());
    QCOMPARE(edits->markup(), marking);
    marking->done();
    QVERIFY(!edits->busy());
    QCOMPARE(changed.count(), 0);
    QCOMPARE(list->paths(), QStringList{chosen});
    QVERIFY(!QFileInfo::exists(images));

    marking = markFrom(edit);
    QVERIFY(marking);
    marking->choose(Colour::Red);
    drawLine(marking, QPointF(100, 600), QPointF(1100, 600));
    marking->done();
    QVERIFY(!edits->busy());
    QCOMPARE(changed.count(), 1);
    const QString drawing = list->paths().value(0);
    QVERIFY(drawing != chosen);
    QCOMPARE(QFileInfo(drawing).fileName(), QStringLiteral("IMG_0042.jpg"));
    QVERIFY(QFileInfo(drawing).absolutePath().startsWith(QDir(images).absolutePath()));
    QCOMPARE(edits->originalOf(drawing), drawing);
    QVERIFY(Air::Photo::jpegIsClean(readFile(drawing)));
    const QImage drawn(drawing);
    QCOMPARE(drawn.size(), QSize(1200, 900));
    const QRgb lineRed = Markup::rgbOf(Colour::Red);
    QVERIFY(near(drawn.pixel(300, 600), lineRed, 40));
    QVERIFY(near(drawn.pixel(900, 600), lineRed, 40));
    QVERIFY(near(drawn.pixel(900, 750), white, 24));
    QVERIFY(near(drawn.pixel(300, 750), blue, 24));
    QCOMPARE(readFile(chosen), chosenBytes);

    // Crop and rotate starts from the drawing, which stays while the crop stands for it.
    AirPhotoEditor* editor = openFrom(edit);
    QVERIFY(editor);
    QCOMPARE(editor->edit(), Edit());
    editor->choose(Ratio::Square);
    editor->done();
    const QString crop = list->paths().value(0);
    QVERIFY(crop != drawing);
    QCOMPARE(edits->originalOf(crop), drawing);
    QVERIFY(QFileInfo::exists(drawing));
    const QImage cropped(crop);
    QCOMPARE(cropped.size(), QSize(900, 900));
    QVERIFY(near(cropped.pixel(300, 600), lineRed, 40));
    // Again at that edit; Set back goes back to the drawing, not to the photo chosen.
    editor = openFrom(edit);
    QVERIFY(editor);
    QCOMPARE(editor->edit().ratio, Ratio::Square);
    editor->setBack();
    editor->done();
    QCOMPARE(list->paths(), QStringList{drawing});
    QVERIFY(!QFileInfo::exists(crop));
    QVERIFY(QFileInfo::exists(drawing));

    // A drawing on a crop: on its pixels, in its place; the crop goes, and so does the drawing it was made from.
    editor = openFrom(edit);
    editor->choose(Ratio::Square);
    editor->done();
    const QString secondCrop = list->paths().value(0);
    marking = markFrom(edit);
    QVERIFY(marking);
    marking->choose(Colour::Blue);
    drawLine(marking, QPointF(250, 200), QPointF(350, 200));
    marking->done();
    const QString onCrop = list->paths().value(0);
    QVERIFY(onCrop != secondCrop);
    QCOMPARE(QImageReader(onCrop).size(), QSize(900, 900));
    QVERIFY(!QFileInfo::exists(secondCrop));
    QVERIFY(!QFileInfo::exists(drawing));
    QVERIFY(!QFileInfo::exists(QFileInfo(drawing).absolutePath()));
    const QImage both(onCrop);
    QVERIFY(near(both.pixel(300, 600), lineRed, 40));
    QVERIFY(near(both.pixel(300, 200), Markup::rgbOf(Colour::Blue), 60));

    // Cancel changes nothing.
    marking = markFrom(edit);
    drawLine(marking, QPointF(10, 10), QPointF(800, 800));
    marking->cancel();
    QCOMPARE(list->paths(), QStringList{onCrop});
    QVERIFY(QFileInfo::exists(onCrop));

    // Nothing went: removed with the dialog; the photo chosen is never written.
    delete list;
    QVERIFY(!QFileInfo::exists(onCrop));
    QCOMPARE(readFile(chosen), chosenBytes);
}

/** Send sends the clean copy of the drawing in the photo's place, its lines in it. */
void TestAirPhotoEditor::sendSendsTheDrawing()
{
    setupForm();
    const QString chosen = photo(QStringLiteral("garden.jpg"), QSize(1200, 900));
    const QByteArray chosenBytes = readFile(chosen);
    form->offer({chosen});
    AirDialog* const dialog = dialogIn(form.get());
    QVERIFY(dialog);
    AirPhotoMarkupEditor* const marking =
        markFrom(dialog->findChild<QAbstractButton*>(QStringLiteral("filePhotoEdit")));
    QVERIFY(marking);
    marking->choose(Colour::Red);
    drawLine(marking, QPointF(100, 600), QPointF(1100, 600));
    marking->done();
    const QString drawing = dialog->findChild<OutgoingFileList*>()->paths().value(0);
    QVERIFY(QFileInfo(drawing).absolutePath().startsWith(QDir(form->editsFolder()).absolutePath()));
    click(dialog->findChild<AirButton*>(QStringLiteral("dialogConfirm")));
    QTRY_VERIFY(!dialogIn(form.get()));
    QTRY_COMPARE(form->sends, 1);
    QCOMPARE(form->sent.size(), 1);
    const QString went = form->sent.at(0);
    const QRegularExpression cleanName(QStringLiteral("^photo_[0-9a-f]{8}\\.jpg$"));
    QVERIFY2(cleanName.match(QFileInfo(went).fileName()).hasMatch(), qPrintable(went));
    QCOMPARE(QFileInfo(went).absolutePath(), QDir(form->mediaFolder()).absolutePath());
    QVERIFY(Air::MediaClean::isClean(readFile(went)));
    const QImage sent(went);
    QCOMPARE(sent.size(), QSize(1200, 900));
    QVERIFY(near(sent.pixel(300, 600), Markup::rgbOf(Colour::Red), 40));
    QVERIFY(near(sent.pixel(300, 750), blue, 24));
    QCOMPARE(readFile(chosen), chosenBytes);
}

/** A Display P3 photo drawn on goes with its profile and its own pixels round the lines. */
void TestAirPhotoEditor::aDisplayP3PhotoDrawnOnKeepsItsProfile()
{
#if QT_VERSION < QT_VERSION_CHECK(5, 14, 0)
    QSKIP("No colour spaces in this Qt");
#else
    QImage picture(1200, 900, QImage::Format_RGB32);
    picture.fill(qRgb(200, 40, 40));
    picture.setColorSpace(QColorSpace(QColorSpace::DisplayP3));
    const QString chosen = files->filePath(QStringLiteral("p3.jpg"));
    QVERIFY(picture.save(chosen, "JPEG", 95));
    if (Edits::iccOf(chosen).isEmpty()) {
        QSKIP("This Qt writes no ICC profile into a JPEG");
    }
    AirPhotoEdits edits(files->filePath(QStringLiteral("images")));
    auto* const list = new OutgoingFileList({chosen}, window.get(), &edits);
    list->show();
    AirPhotoMarkupEditor* const marking = markFrom(qobject_cast<QAbstractButton*>(list->editControls().value(0)));
    QVERIFY(marking);
    marking->choose(Colour::White);
    drawLine(marking, QPointF(60, 450), QPointF(1140, 450));
    marking->done();
    const QString went = list->paths().value(0);
    QVERIFY(went != chosen);
    const QImage sent(went);
    QCOMPARE(sent.size(), QSize(1200, 900));
    QCOMPARE(sent.colorSpace(), QColorSpace(QColorSpace::DisplayP3));
    QCOMPARE(Edits::iccOf(went), Edits::iccOf(chosen));
    QVERIFY(near(sent.pixel(600, 200), qRgb(200, 40, 40), 8));
    QVERIFY(near(sent.pixel(600, 450), white, 24));
    QVERIFY(!readFile(went).contains("Exif"));
#endif
}

/**
 * Pictures for the eyes, only with KHANDAQ_PHOTO_EDIT_SHOTS: the dialog with Edit photo, the editor as it opens, held
 * to 1:1, turned, and its keyboard focus; Edit photo's menu, Draw and write as it opens, drawn and written on, its
 * keyboard focus and Add text; light and dark, left to right and right to left.
 */
void TestAirPhotoEditor::photoEditShots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_PHOTO_EDIT_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_PHOTO_EDIT_SHOTS names no folder for the pictures");
    }
    setupForm();
    QVERIFY(QDir().mkpath(folder));
    const QDir into(folder);
    form->resize(1100, 760);
    const QString chosen = photo(QStringLiteral("IMG_2048.jpg"), QSize(1200, 900));
    const auto save = [&into, this](const QString& name) {
        QCoreApplication::processEvents();
        QTest::qWait(300);
        return form->window()->grab().save(into.filePath(name));
    };
    for (const bool rightToLeft : {false, true}) {
        form->setLayoutDirection(rightToLeft ? Qt::RightToLeft : Qt::LeftToRight);
        for (const bool dark : {false, true}) {
            const QString tail = QStringLiteral("-%1-%2.png")
                                     .arg(rightToLeft ? QStringLiteral("rtl") : QStringLiteral("ltr"),
                                          dark ? QStringLiteral("dark") : QStringLiteral("light"));
            settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
            AirStyle::instance().follow(*settings, style, nullptr);
            form->offer({chosen});
            AirDialog* const dialog = dialogIn(form.get());
            QVERIFY(dialog);
            QVERIFY(save(QStringLiteral("dialog") + tail));
            AirPhotoEditor* const editor =
                openFrom(dialog->findChild<QAbstractButton*>(QStringLiteral("filePhotoEdit")));
            QVERIFY(editor);
            QVERIFY(save(QStringLiteral("editor") + tail));
            editor->choose(Ratio::Square);
            QVERIFY(save(QStringLiteral("editor-square") + tail));
            editor->rotate();
            QTest::keyClick(editor->canvas(), Qt::Key_Tab);
            QTest::keyClick(QApplication::focusWidget(), Qt::Key_Backtab);
            QVERIFY(save(QStringLiteral("editor-turned-focus") + tail));
            editor->done();
            QVERIFY(save(QStringLiteral("dialog-edited") + tail));
            // KHANDAQ (11.12.2026): Edit photo's menu (a window of its own), and Draw and write.
            click(dialog->findChild<QAbstractButton*>(QStringLiteral("filePhotoEdit")));
            QMenu* const menu = editMenu();
            QVERIFY(menu);
            QTest::qWait(200);
            QVERIFY(menu->grab().save(into.filePath(QStringLiteral("menu") + tail)));
            QTest::keyClick(menu, Qt::Key_Down);
            keyOnMenu(menu, Qt::Key_Return, form.get());
            QVERIFY(QTest::qWaitFor([this] { return markupIn(form->window()) != nullptr; }, 5000));
            AirPhotoMarkupEditor* const marking = markupIn(form->window());
            QVERIFY(save(QStringLiteral("markup") + tail));
            marking->choose(Colour::Red);
            drawLine(marking, QPointF(80, 650), QPointF(820, 700));
            QTest::mouseClick(marking->canvas(), Qt::LeftButton, Qt::NoModifier,
                              marking->onScreen(QPointF(450, 200)).toPoint());
            marking->choose(Colour::Yellow);
            // "Salam" in Arabic, from right to left.
            const QString arabic = QString::fromUtf8("\xd8\xb3\xd9\x84\xd8\xa7\xd9\x85");
            marking->addWords(rightToLeft ? arabic : QStringLiteral("Salam"));
            QVERIFY(save(QStringLiteral("markup-drawn") + tail));
            QTest::keyClick(marking->canvas(), Qt::Key_Tab);
            QVERIFY(save(QStringLiteral("markup-focus") + tail));
            marking->askForText();
            QVERIFY(save(QStringLiteral("markup-addtext") + tail));
            addTextIn(form->window())->cancel();
            QTRY_VERIFY(!addTextIn(form->window()));
            marking->done();
            QVERIFY(save(QStringLiteral("dialog-drawn") + tail));
            dialog->cancel();
            QTRY_VERIFY(!dialogIn(form.get()));
            // An album: Edit photo in the top start corner of each photo's square, none on a video's.
            const QString video = files->filePath(QStringLiteral("sea.mp4"));
            QVERIFY(writeFile(video, QByteArray(2500, 'v')));
            form->offer({chosen, video, photo(QStringLiteral("IMG_2049.png"), QSize(600, 800))});
            AirDialog* const albumDialog = dialogIn(form.get());
            QVERIFY(albumDialog);
            QVERIFY(save(QStringLiteral("album") + tail));
            albumDialog->cancel();
            QTRY_VERIFY(!dialogIn(form.get()));
        }
    }
    settings->setThemeMode(Settings::ThemeMode::Light);
    AirStyle::instance().follow(*settings, style, nullptr);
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
    TestAirPhotoEditor test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "airphotoeditor_test.moc"
