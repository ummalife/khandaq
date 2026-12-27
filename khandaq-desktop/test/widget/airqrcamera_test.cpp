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

// KHANDAQ (parity CNT-03, wave 3; docs/LINKS.md section 7): a QR code read with the camera. The
// pictures come from a camera of the test (made-up frames, never the computer's): the codes of
// tools/links/qr_vectors.json drawn by the app, turned, small, among noise, or none; the reader
// takes them as the camera of calls gives them, reads them off the main thread, and hands on what
// a form takes as a picture's outcome is.

#include "src/model/air/airqr.h"
#include "src/model/air/airyou.h"
#include "src/platform/mediaaccess.h"
#include "src/video/videoframe.h"
#include "src/video/videosource.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airqrbutton.h"
#include "src/widget/air/airqrcamera.h"
#include "src/widget/air/airstrings.h"
#include "test/widget/picturecamerakit.h"

#include <QAbstractButton>
#include <QElapsedTimer>
#include <QFile>
#include <QGraphicsView>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QLabel>
#include <QPainter>
#include <QSignalSpy>
#include <QThread>
#include <QTransform>
#include <QtTest/QtTest>

#include <atomic>
#include <memory>


#ifndef KHANDAQ_QR_VECTORS
#error "KHANDAQ_QR_VECTORS names tools/links/qr_vectors.json (cmake/Testing.cmake)"
#endif

using Air::QrOutcome;
using Kind = QrOutcome::Kind;

Q_DECLARE_METATYPE(Air::QrOutcome)

using PictureCameraKit::PictureCamera;
using Text = AirStrings::Text;

namespace {
/** The words of the app, in the language of the test. */
QString said(Text text)
{
    return AirStrings::text(text);
}

/** The first text of a vector of tools/links/qr_vectors.json. */
QString vectorText(const QString& id)
{
    QFile file(QStringLiteral(KHANDAQ_QR_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QString();
    }
    const QJsonArray cases =
        QJsonDocument::fromJson(file.readAll()).object().value(QStringLiteral("cases")).toArray();
    for (const QJsonValue& value : cases) {
        const QJsonObject vector = value.toObject();
        if (vector.value(QStringLiteral("id")).toString() == id) {
            return vector.value(QStringLiteral("texts")).toArray().first().toString();
        }
    }
    return QString();
}

/** The code the app draws of text, modules of moduleSide pixels. */
QImage codeOf(const QString& text, int moduleSide = 6)
{
    return Air::qrImage(Air::qrModules(text), moduleSide);
}

/**
 * A picture of the camera, 640 by 480: a grey room with a shelf, and the code side pixels wide in
 * its middle (0: as drawn), turned by turn degrees; none for a null code.
 */
QImage frameWith(const QImage& code, int side = 300, qreal turn = 0)
{
    QImage frame(640, 480, QImage::Format_RGB888);
    frame.fill(QColor(0x6b, 0x70, 0x75));
    QPainter painter(&frame);
    painter.fillRect(QRect(0, 380, 640, 100), QColor(0x8a, 0x6f, 0x52));
    painter.fillRect(QRect(40, 60, 120, 200), QColor(0x2f, 0x4f, 0x6f));
    if (!code.isNull()) {
        painter.translate(320, 240);
        painter.rotate(turn);
        const QImage scaled =
            side > 0 ? code.scaled(side, side, Qt::KeepAspectRatio, Qt::FastTransformation) : code;
        painter.drawImage(QPoint(-scaled.width() / 2, -scaled.height() / 2), scaled);
    }
    return frame;
}

/** Pixels of noise, the same in each run. */
QImage noise()
{
    QImage frame(640, 480, QImage::Format_RGB888);
    quint32 random = 20261213;
    for (int y = 0; y < frame.height(); ++y) {
        uchar* const line = frame.scanLine(y);
        for (int x = 0; x < frame.width() * 3; ++x) {
            random = random * 1664525u + 1013904223u;
            line[x] = static_cast<uchar>(random >> 24);
        }
    }
    return frame;
}

/**
 * The app's decoder, telling which threads it ran on and how many of its calls overlapped; each
 * call takes at least slowMs.
 */
struct WatchedDecoder
{
    std::shared_ptr<std::atomic<int>> calls = std::make_shared<std::atomic<int>>(0);
    std::shared_ptr<std::atomic<int>> onMain = std::make_shared<std::atomic<int>>(0);
    std::shared_ptr<std::atomic<int>> now = std::make_shared<std::atomic<int>>(0);
    std::shared_ptr<std::atomic<int>> most = std::make_shared<std::atomic<int>>(0);
    Air::QrDecode decode(int slowMs = 0)
    {
        const Air::QrDecode inner = Air::qrDecode();
        const auto counted = calls;
        const auto main = onMain;
        const auto running = now;
        const auto highest = most;
        QThread* const mainThread = QThread::currentThread();
        return [inner, counted, main, running, highest, mainThread, slowMs](const QImage& gray) {
            ++*counted;
            if (QThread::currentThread() == mainThread) {
                ++*main;
            }
            const int together = ++*running;
            int seen = highest->load();
            while (together > seen && !highest->compare_exchange_weak(seen, together)) {
            }
            QThread::msleep(static_cast<unsigned long>(slowMs));
            auto codes = inner(gray);
            --*running;
            return codes;
        };
    }
};

/** The shown dialog of a window; null for none. */
AirDialog* shownDialog(QWidget* window)
{
    for (AirDialog* const dialog : window->findChildren<AirDialog*>()) {
        if (dialog->isVisible()) {
            return dialog;
        }
    }
    return nullptr;
}

/** The words of the dialog's labels, joined. */
QString wordsOf(QWidget* dialog)
{
    QStringList words;
    for (const QLabel* const label : dialog->findChildren<QLabel*>()) {
        if (label->isVisible() && !label->text().isEmpty()) {
            words << label->text();
        }
    }
    return words.join(QStringLiteral(" | "));
}

/** The visible button of the dialog that says text; null for none. */
QAbstractButton* buttonSaying(QWidget* dialog, const QString& text)
{
    for (QAbstractButton* const button : dialog->findChildren<QAbstractButton*>()) {
        if (button->isVisible() && button->text() == text) {
            return button;
        }
    }
    return nullptr;
}

/**
 * The window over the screen where a part of it is selected (ScreenshotGrabber's), open; null for
 * none. Offscreen, its picture of the screen is of the test's windows alone.
 */
QWidget* screenSelection()
{
    for (QWidget* const top : QApplication::topLevelWidgets()) {
        if (qobject_cast<QGraphicsView*>(top) && top->isVisible()) {
            return top;
        }
    }
    return nullptr;
}
} // namespace

class TestAirQrCamera : public QObject
{
    Q_OBJECT
private slots:
    void init();
    void cleanup();
    void aPictureGivesWhatItsCodeGives_data();
    void aPictureGivesWhatItsCodeGives();
    void picturesWithoutACodeOfOursKeepItReading();
    void aCodeNotOursIsSaidAndTheReadingGoesOn();
    void theReadingIsOffTheMainThreadAndAtItsPace();
    void onePictureIsReadAtATime();
    void theMenuOffersTheCameraFirstAndHandsOnItsCode();
    void theCameraClosesWithWhatItFound();
    void cameraOfTheMenuReadsAndHandsOnALink();
    void cancelClosesTheCameraAndGivesNothing();
    void noCameraIsSaid();
    void aCameraTheSystemRefusesSaysHowToAllowIt();
    void aCameraTheSystemHasNotAskedForIsAskedFirst();
    void theScreenIsTakenWhereTheSystemLetsItBeRecorded();
    void aScreenTheSystemRefusesSaysHowToAllowIt();
    void aScreenTheSystemHasNotAskedForIsAskedFirst();
    void thePictureShownIsMirrored();
    void aCameraWithoutPicturesHasFailed();
    void aCameraThatDoesNotOpenIsSaid();

private:
    std::unique_ptr<QWidget> window;
    std::unique_ptr<PictureCamera> camera;
    int prepared = 0;
    int restored = 0;
};

void TestAirQrCamera::init()
{
    qRegisterMetaType<Air::QrOutcome>();
    window.reset(new QWidget());
    window->resize(800, 700);
    window->show();
    QVERIFY(QTest::qWaitForWindowExposed(window.get()));
    camera.reset(new PictureCamera());
    prepared = 0;
    restored = 0;
    AirQrCamera::Camera given;
    given.source = camera.get();
    given.present = [] { return true; };
    given.prepare = [this] { ++prepared; };
    given.restore = [this] { ++restored; };
    AirQrCamera::setCamera(given);
    MediaAccess::setSystemForTests([](MediaAccess::Device) { return MediaAccess::State::Granted; },
                                   [](MediaAccess::Device) { return true; });
}

void TestAirQrCamera::cleanup()
{
    AirQrCamera::setCamera(AirQrCamera::Camera());
    MediaAccess::setSystemForTests(nullptr, nullptr);
    window.reset();
    camera.reset();
    // A selection of the screen that a test opened closes as Escape closes it.
    if (QWidget* const selection = screenSelection()) {
        QTest::keyClick(selection, Qt::Key_Escape);
    }
    QTRY_VERIFY(screenSelection() == nullptr);
}

void TestAirQrCamera::aPictureGivesWhatItsCodeGives_data()
{
    QTest::addColumn<QImage>("frame");
    QTest::addColumn<int>("kind");
    QTest::addColumn<QString>("value");
    const QString id = vectorText(QStringLiteral("bare-id"));
    const QString link = vectorText(QStringLiteral("person"));
    const QString group = vectorText(QStringLiteral("group"));
    QVERIFY(!id.isEmpty() && !link.isEmpty() && !group.isEmpty());
    const int idKind = static_cast<int>(Kind::Id);
    const int linkKind = static_cast<int>(Kind::Link);
    const QString person = QStringLiteral("u");
    QTest::newRow("an ID") << frameWith(codeOf(id)) << idKind << id;
    QTest::newRow("a person's link") << frameWith(codeOf(link)) << linkKind << person;
    QTest::newRow("a group's link") << frameWith(codeOf(group)) << linkKind << QStringLiteral("g");
    QTest::newRow("turned") << frameWith(codeOf(link), 300, 23) << linkKind << person;
    QTest::newRow("small") << frameWith(codeOf(link, 2), 0) << linkKind << person;
    QTest::newRow("a link of ours cut") << frameWith(codeOf(vectorText(QStringLiteral("cut"))))
                                        << static_cast<int>(Kind::Damaged) << QString();
}

void TestAirQrCamera::aPictureGivesWhatItsCodeGives()
{
    QFETCH(QImage, frame);
    QFETCH(int, kind);
    QFETCH(QString, value);
    AirQrCameraReader reader(Air::qrDecode(), nullptr, 0);
    QSignalSpy found(&reader, &AirQrCameraReader::found);
    reader.start(camera.get());
    camera->push(frame);
    QTRY_COMPARE_WITH_TIMEOUT(found.count(), 1, 5000);
    const QrOutcome outcome = found.first().first().value<QrOutcome>();
    QCOMPARE(static_cast<int>(outcome.kind), kind);
    if (outcome.kind == Kind::Id) {
        QCOMPARE(outcome.value, value);
    } else if (outcome.kind == Kind::Link) {
        QCOMPARE(outcome.link.kind, value);
    }
    QVERIFY(!reader.isRunning());
}

void TestAirQrCamera::picturesWithoutACodeOfOursKeepItReading()
{
    AirQrCameraReader reader(Air::qrDecode(), nullptr, 0);
    QSignalSpy found(&reader, &AirQrCameraReader::found);
    QSignalSpy notOurs(&reader, &AirQrCameraReader::notOurs);
    reader.start(camera.get());
    for (const QImage& frame : {noise(), frameWith(QImage()), noise()}) {
        camera->push(frame);
        const int before = reader.picturesRead();
        QTRY_VERIFY_WITH_TIMEOUT(reader.picturesRead() > before, 5000);
    }
    QTest::qWait(300);
    QCOMPARE(found.count(), 0);
    QCOMPARE(notOurs.count(), 0);
    QVERIFY(reader.isRunning());
    QCOMPARE(camera->subscribers, 1);
    // A code that comes later is read then.
    camera->push(frameWith(codeOf(vectorText(QStringLiteral("person")))));
    QTRY_COMPARE_WITH_TIMEOUT(found.count(), 1, 5000);
}

void TestAirQrCamera::aCodeNotOursIsSaidAndTheReadingGoesOn()
{
    AirQrCameraReader reader(Air::qrDecode(), nullptr, 0);
    QSignalSpy found(&reader, &AirQrCameraReader::found);
    QSignalSpy notOurs(&reader, &AirQrCameraReader::notOurs);
    reader.start(camera.get());
    camera->push(frameWith(codeOf(vectorText(QStringLiteral("wifi")))));
    QTRY_COMPARE_WITH_TIMEOUT(notOurs.count(), 1, 5000);
    QVERIFY(reader.isRunning());
    QCOMPARE(found.count(), 0);
    camera->push(frameWith(codeOf(vectorText(QStringLiteral("bare-id")))));
    QTRY_COMPARE_WITH_TIMEOUT(found.count(), 1, 5000);
}

void TestAirQrCamera::theReadingIsOffTheMainThreadAndAtItsPace()
{
    WatchedDecoder watched;
    AirQrCameraReader reader(watched.decode(), nullptr, 400);
    reader.start(camera.get());
    // Thirty pictures a second for a second, none with a code: at most one read each 400 ms.
    QElapsedTimer clock;
    clock.start();
    while (clock.elapsed() < 1000) {
        camera->push(noise());
        QTest::qWait(33);
    }
    QTRY_VERIFY_WITH_TIMEOUT(*watched.calls > 0, 5000);
    QVERIFY2(reader.picturesRead() <= 4, qPrintable(QString::number(reader.picturesRead())));
    QCOMPARE(watched.onMain->load(), 0);
}

void TestAirQrCamera::onePictureIsReadAtATime()
{
    // A slow reader and no pace of its own: the pictures that come meanwhile wait, the latest is
    // read next, never two at once.
    WatchedDecoder watched;
    AirQrCameraReader reader(watched.decode(150), nullptr, 0);
    reader.start(camera.get());
    QElapsedTimer clock;
    clock.start();
    while (clock.elapsed() < 1200) {
        camera->push(noise());
        QTest::qWait(20);
    }
    QTRY_VERIFY_WITH_TIMEOUT(*watched.calls >= 3, 5000);
    QCOMPARE(watched.most->load(), 1);
    reader.stop();
}

void TestAirQrCamera::theMenuOffersTheCameraFirstAndHandsOnItsCode()
{
    AirQrButton button(window.get(), Air::qrDecode());
    button.show();
    QSignalSpy done(&button, &AirQrButton::done);
    // The menu runs its own loop until the keys choose Camera.
    const QStringList texts = PictureCameraKit::chooseCamera(&button);
    QVERIFY(texts.size() >= 3);
    QCOMPARE(texts.first(), said(Text::QrFromCamera));
    QCOMPARE(texts.at(1), said(Text::QrFromPicture));
    QCOMPARE(texts.at(2), said(Text::QrFromClipboard));
    QCOMPARE(camera->subscribers, 1);
    camera->push(frameWith(codeOf(vectorText(QStringLiteral("bare-id")))));
    QTRY_COMPARE_WITH_TIMEOUT(done.count(), 1, 5000);
    const QrOutcome outcome = done.first().first().value<QrOutcome>();
    QCOMPARE(outcome.kind, Kind::Id);
    QCOMPARE(outcome.value, vectorText(QStringLiteral("bare-id")));
    QCOMPARE(camera->subscribers, 0);
}

void TestAirQrCamera::theCameraClosesWithWhatItFound()
{
    AirQrCameraReader reader(Air::qrDecode(), nullptr, 0);
    QSignalSpy found(&reader, &AirQrCameraReader::found);
    reader.start(camera.get());
    QCOMPARE(camera->subscribers, 1);
    camera->push(frameWith(codeOf(vectorText(QStringLiteral("person")))));
    QTRY_COMPARE_WITH_TIMEOUT(found.count(), 1, 5000);
    QCOMPARE(camera->subscribers, 0);
    // What comes after is not read, nor told.
    camera->push(frameWith(codeOf(vectorText(QStringLiteral("bare-id")))));
    QTest::qWait(300);
    QCOMPARE(found.count(), 1);
}

void TestAirQrCamera::cameraOfTheMenuReadsAndHandsOnALink()
{
    QList<QrOutcome> given;
    QWidget* const dialog =
        AirQrCamera::open(window.get(), Air::qrDecode(),
                          [&given](const QrOutcome& outcome) { given.append(outcome); });
    QVERIFY(dialog);
    QCOMPARE(prepared, 1);
    QCOMPARE(camera->subscribers, 1);
    QVERIFY(wordsOf(dialog).contains(said(Text::QrCameraTitle)));
    QVERIFY(wordsOf(dialog).contains(said(Text::QrCameraPoint)));
    camera->push(frameWith(codeOf(vectorText(QStringLiteral("wifi")))));
    QTRY_VERIFY_WITH_TIMEOUT(wordsOf(dialog).contains(said(Text::QrNoId)), 5000);
    camera->push(frameWith(codeOf(vectorText(QStringLiteral("person")))));
    QTRY_COMPARE_WITH_TIMEOUT(given.size(), 1, 5000);
    QCOMPARE(given.first().kind, Kind::Link);
    QCOMPARE(camera->subscribers, 0);
    QCOMPARE(restored, 1);
    QTRY_VERIFY(shownDialog(window.get()) == nullptr);
}

void TestAirQrCamera::cancelClosesTheCameraAndGivesNothing()
{
    int given = 0;
    QWidget* const dialog =
        AirQrCamera::open(window.get(), Air::qrDecode(), [&given](const QrOutcome&) { ++given; });
    QVERIFY(dialog);
    QCOMPARE(camera->subscribers, 1);
    QAbstractButton* const cancel = buttonSaying(dialog, said(Text::Cancel));
    QVERIFY(cancel);
    cancel->click();
    QCOMPARE(camera->subscribers, 0);
    QCOMPARE(restored, 1);
    camera->push(frameWith(codeOf(vectorText(QStringLiteral("person")))));
    QTest::qWait(300);
    QCOMPARE(given, 0);
}

void TestAirQrCamera::noCameraIsSaid()
{
    AirQrCamera::Camera none;
    none.present = [] { return false; };
    none.source = camera.get();
    AirQrCamera::setCamera(none);
    QVERIFY(!AirQrCamera::hasCamera());
    QWidget* const dialog =
        AirQrCamera::open(window.get(), Air::qrDecode(), [](const QrOutcome&) {});
    QVERIFY(dialog);
    QVERIFY(wordsOf(dialog).contains(said(Text::QrNoCamera)));
    QCOMPARE(camera->subscribers, 0);
    AirQrCamera::setCamera(AirQrCamera::Camera());
    QVERIFY(!AirQrCamera::hasCamera());
}

void TestAirQrCamera::aCameraTheSystemRefusesSaysHowToAllowIt()
{
    MediaAccess::setSystemForTests([](MediaAccess::Device) { return MediaAccess::State::Denied; },
                                   [](MediaAccess::Device) { return false; });
    QVERIFY(AirQrCamera::open(window.get(), Air::qrDecode(), [](const QrOutcome&) {}) == nullptr);
    AirDialog* const dialog = shownDialog(window.get());
    QVERIFY(dialog);
    QVERIFY(wordsOf(dialog).contains(said(Text::QrCameraDenied)));
    QVERIFY(buttonSaying(dialog, said(Text::CallOpenSettings)));
    QCOMPARE(camera->subscribers, 0);
}

void TestAirQrCamera::aCameraTheSystemHasNotAskedForIsAskedFirst()
{
    int asked = 0;
    bool answer = false;
    using MediaAccess::State;
    MediaAccess::setSystemForTests([](MediaAccess::Device) { return State::Undecided; },
                                   [&asked, &answer](MediaAccess::Device) {
                                       ++asked;
                                       return answer;
                                   });
    // No: the words of a refusal.
    AirQrCamera::open(window.get(), Air::qrDecode(), [](const QrOutcome&) {});
    QTRY_VERIFY(shownDialog(window.get()) != nullptr);
    QCOMPARE(asked, 1);
    QVERIFY(wordsOf(shownDialog(window.get())).contains(said(Text::QrCameraDenied)));
    QCOMPARE(camera->subscribers, 0);
    shownDialog(window.get())->cancel();
    QTRY_VERIFY(shownDialog(window.get()) == nullptr);
    // Yes: the camera's picture.
    answer = true;
    AirQrCamera::open(window.get(), Air::qrDecode(), [](const QrOutcome&) {});
    QTRY_COMPARE(camera->subscribers, 1);
    QCOMPARE(asked, 2);
    QVERIFY(wordsOf(shownDialog(window.get())).contains(said(Text::QrCameraTitle)));
}

// KHANDAQ (parity CNT-03): QR from the screen asks the system first, as the camera does; the
// system's question here is the test's (MediaAccess::setSystemForTests).
void TestAirQrCamera::theScreenIsTakenWhereTheSystemLetsItBeRecorded()
{
    QList<MediaAccess::Device> told;
    int asked = 0;
    using MediaAccess::State;
    MediaAccess::setSystemForTests(
        [&told](MediaAccess::Device device) {
            told.append(device);
            return State::Granted;
        },
        [&asked](MediaAccess::Device) {
            ++asked;
            return true;
        });
    AirQrButton button(window.get(), Air::qrDecode());
    button.show();
    const QStringList texts = PictureCameraKit::chooseEntry(&button, 3);
    QCOMPARE(texts.value(3), said(Text::QrFromScreen));
    QTRY_VERIFY(screenSelection() != nullptr);
    QVERIFY(told.contains(MediaAccess::Device::Screen));
    QCOMPARE(asked, 0);
    QVERIFY(shownDialog(window.get()) == nullptr);
}

void TestAirQrCamera::aScreenTheSystemRefusesSaysHowToAllowIt()
{
    int asked = 0;
    using MediaAccess::State;
    MediaAccess::setSystemForTests([](MediaAccess::Device) { return State::Denied; },
                                   [&asked](MediaAccess::Device) {
                                       ++asked;
                                       return false;
                                   });
    AirQrButton button(window.get(), Air::qrDecode());
    button.show();
    const QStringList texts = PictureCameraKit::chooseEntry(&button, 3);
    QCOMPARE(texts.value(3), said(Text::QrFromScreen));
    QTRY_VERIFY(shownDialog(window.get()) != nullptr);
    AirDialog* const dialog = shownDialog(window.get());
    QVERIFY(wordsOf(dialog).contains(said(Text::QrScreenDeniedTitle)));
    QVERIFY(wordsOf(dialog).contains(said(Text::QrScreenDenied)));
    QVERIFY(buttonSaying(dialog, said(Text::CallOpenSettings)));
    QVERIFY(screenSelection() == nullptr);
    QCOMPARE(asked, 0);
}

void TestAirQrCamera::aScreenTheSystemHasNotAskedForIsAskedFirst()
{
    QList<MediaAccess::Device> asked;
    bool answer = false;
    using MediaAccess::State;
    MediaAccess::setSystemForTests([](MediaAccess::Device) { return State::Undecided; },
                                   [&asked, &answer](MediaAccess::Device device) {
                                       asked.append(device);
                                       return answer;
                                   });
    AirQrButton button(window.get(), Air::qrDecode());
    button.show();
    // No: the words of a refusal, and the screen untouched.
    PictureCameraKit::chooseEntry(&button, 3);
    QTRY_VERIFY(shownDialog(window.get()) != nullptr);
    QCOMPARE(asked.size(), 1);
    QVERIFY(asked.first() == MediaAccess::Device::Screen);
    QVERIFY(wordsOf(shownDialog(window.get())).contains(said(Text::QrScreenDenied)));
    QVERIFY(screenSelection() == nullptr);
    shownDialog(window.get())->cancel();
    QTRY_VERIFY(shownDialog(window.get()) == nullptr);
    // Yes: the selection over the screen.
    answer = true;
    PictureCameraKit::chooseEntry(&button, 3);
    QTRY_VERIFY(screenSelection() != nullptr);
    QCOMPARE(asked.size(), 2);
    QVERIFY(shownDialog(window.get()) == nullptr);
}

void TestAirQrCamera::thePictureShownIsMirrored()
{
    QWidget* const dialog =
        AirQrCamera::open(window.get(), Air::qrDecode(), [](const QrOutcome&) {});
    QVERIFY(dialog);
    AirQrViewfinder* const view = dialog->findChild<AirQrViewfinder*>();
    QVERIFY(view);
    QImage marked(640, 480, QImage::Format_RGB888);
    marked.fill(Qt::black);
    QPainter(&marked).fillRect(QRect(0, 0, 100, 480), Qt::white);
    camera->push(marked);
    QTRY_VERIFY(!view->shown().isNull());
    // The white band at the left of what the camera gives stands at the right of what is shown.
    QCOMPARE(QColor(view->shown().pixel(view->shown().width() - 10, 240)), QColor(Qt::white));
    QCOMPARE(QColor(view->shown().pixel(10, 240)), QColor(Qt::black));
}

void TestAirQrCamera::aCameraWithoutPicturesHasFailed()
{
    AirQrCameraReader reader(Air::qrDecode(), nullptr, 0, 200);
    QSignalSpy failed(&reader, &AirQrCameraReader::failed);
    reader.start(camera.get());
    QCOMPARE(camera->subscribers, 1);
    QTRY_COMPARE_WITH_TIMEOUT(failed.count(), 1, 3000);
    QVERIFY(!reader.isRunning());
    QCOMPARE(camera->subscribers, 0);
    // One that gives a picture in time has not.
    AirQrCameraReader seeing(Air::qrDecode(), nullptr, 0, 200);
    QSignalSpy seeingFailed(&seeing, &AirQrCameraReader::failed);
    seeing.start(camera.get());
    camera->push(noise());
    QTest::qWait(500);
    QCOMPARE(seeingFailed.count(), 0);
    QVERIFY(seeing.isRunning());
}

void TestAirQrCamera::aCameraThatDoesNotOpenIsSaid()
{
    int given = 0;
    QWidget* const dialog =
        AirQrCamera::open(window.get(), Air::qrDecode(), [&given](const QrOutcome&) { ++given; });
    QVERIFY(dialog);
    QCOMPARE(camera->subscribers, 1);
    AirQrCamera::cameraFailed();
    QVERIFY(wordsOf(dialog).contains(said(Text::QrCameraFailed)));
    QCOMPARE(camera->subscribers, 0);
    QAbstractButton* const ok = buttonSaying(dialog, said(Text::Ok));
    QVERIFY(ok);
    ok->click();
    QCOMPARE(restored, 1);
    QCOMPARE(given, 0);
}

QTEST_MAIN(TestAirQrCamera)
#include "airqrcamera_test.moc"
