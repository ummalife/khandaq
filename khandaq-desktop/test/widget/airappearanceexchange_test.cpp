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

// KHANDAQ (task 16, stage 5): Export appearance and Import appearance on the device's own path (design/DESIGN.md,
// "Export and import, in detail"): the two rows above Restore default appearance; a file saved and read back to the
// same look; Include my photo off each time and only for a photo whose file is here; the code, or the line of a look
// too large for one; Copy link through a clipboard of the test; a file and a pasted link of an appearance shown in the
// preview and written only by Apply, replacing the look as a whole without the interface size; a photo that travelled
// written clean under a new id and the one it replaced swept; the warnings of a person's colours and Apply waiting;
// refusals said in their words; nothing logged with a path, a name or a link. The router gives a link of kind "a" to
// the reader of its kind, now or once the app is ready. With KHANDAQ_EXCHANGE_SHOTS, the pages drawn offscreen.

#include "src/widget/air/airappearanceexchange.h"

#include "src/model/air/airexchange.h"
#include "src/model/air/airphoto.h"
#include "src/model/air/airyou.h"
#include "src/model/links/linkrouter.h"
#include "src/model/profile/iprofileinfo.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/platform/mediaaccess.h"
#include "src/widget/air/airchatparts.h"
#include "src/widget/air/aircolourspage.h"
#include "src/widget/air/airlocal.h"
#include "src/widget/air/airnewcontact.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airqrbutton.h"
#include "src/widget/air/airqrcamera.h"
#include "src/widget/air/airsettingspage.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/air/airyou.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"
#include "src/widget/translator.h"
#include "test/widget/picturecamerakit.h"

#include <QAbstractButton>
#include <QApplication>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QLabel>
#include <QPainter>
#include <QScopeGuard>
#include <QScrollArea>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QTextEdit>
#include <QtTest/QtTest>

#include <algorithm>
#include <functional>
#include <memory>

#ifndef KHANDAQ_EXCHANGE_VECTORS
#error "KHANDAQ_EXCHANGE_VECTORS names tools/appearance/exchange_vectors.json (cmake/Testing.cmake)"
#endif

namespace Exchange = Air::Exchange;
namespace Wallpaper = Air::Wallpaper;

namespace {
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
    bool askQuestion(const QString&, const QString&, const QString&, const QString&, bool defaultAns,
                     bool) override
    {
        return defaultAns;
    }
    void confirmExecutableOpen(const QFileInfo&) override {}
};

/** IProfileInfo without a Tox: the page asks it nothing here. */
class StillProfileInfo : public QObject, public IProfileInfo
{
    Q_OBJECT
public:
    bool setPassword(const QString&) override
    {
        return false;
    }
    bool deletePassword() override
    {
        return false;
    }
    bool isEncrypted() const override
    {
        return false;
    }
    void copyId() const override {}
    ToxId getSelfId() const override
    {
        return ToxId();
    }
    void changeNospam() override {}
    QString getUsername() const override
    {
        return QString();
    }
    QString getStatusMessage() const override
    {
        return QString();
    }
    void setUsername(const QString&) override {}
    void setStatusMessage(const QString&) override {}
    QString getProfileName() const override
    {
        return QStringLiteral("test");
    }
    QString getProfileFolder() const override
    {
        return QString();
    }
    RenameResult renameProfile(const QString&) override
    {
        return RenameResult::Error;
    }
    SaveResult exportProfile(const QString&) const override
    {
        return SaveResult::Error;
    }
    void removeProfile() override {}
    void logout() override {}
    void logoutToImport(const QString&) override {}
    void copyQr(const QImage&) const override {}
    SaveResult saveQr(const QImage&, const QString&) const override
    {
        return SaveResult::Error;
    }
    SetAvatarResult setAvatar(const QString&) override
    {
        return SetAvatarResult::EmptyPath;
    }
    void removeAvatar() override {}

    SIGNAL_IMPL(StillProfileInfo, idChanged, const ToxId& id)
    SIGNAL_IMPL(StillProfileInfo, usernameChanged, const QString& name)
    SIGNAL_IMPL(StillProfileInfo, statusMessageChanged, const QString& message)
};

QJsonObject vectors()
{
    static const QJsonObject read = [] {
        QFile file(QStringLiteral(KHANDAQ_EXCHANGE_VECTORS));
        return file.open(QIODevice::ReadOnly) ? QJsonDocument::fromJson(file.readAll()).object() : QJsonObject();
    }();
    return read;
}

QByteArray vectorJpeg(const char* name)
{
    return QByteArray::fromBase64(
        vectors().value(QStringLiteral("jpegs")).toObject().value(QLatin1String(name)).toString().toLatin1());
}

/** A look of the vectors: an authored theme, a pattern, every text setting with an interface size of a phone. */
QJsonObject phoneLook()
{
    for (const QJsonValue& item : vectors().value(QStringLiteral("exports")).toArray()) {
        const QJsonObject one = item.toObject();
        if (one.value(QStringLiteral("look")).toObject().value(QStringLiteral("theme")).toString()
            == QLatin1String("sand")) {
            return one.value(QStringLiteral("look")).toObject();
        }
    }
    return QJsonObject();
}

QJsonObject parse(const char* json)
{
    return QJsonDocument::fromJson(QByteArray(json)).object();
}

QJsonObject documentOf(const Settings& settings)
{
    return QJsonDocument::fromJson(settings.getAppearanceDocument()).object();
}

/** What the test's logger heard while it was installed. */
QStringList heard;

void listen(QtMsgType, const QMessageLogContext&, const QString& message)
{
    heard.append(message);
}

QString writeFile(const QDir& folder, const QString& name, const QByteArray& bytes)
{
    QFile file(folder.filePath(name));
    if (!file.open(QIODevice::WriteOnly) || file.write(bytes) != bytes.size()) {
        return QString();
    }
    return file.fileName();
}

bool waitFor(AirImportPage* page)
{
    QElapsedTimer clock;
    clock.start();
    while (page->isBusy() && clock.elapsed() < 15000) {
        QTest::qWait(20);
    }
    QCoreApplication::processEvents();
    return !page->isBusy();
}

QAbstractButton* button(QWidget* holder, const char* name)
{
    return holder->findChild<QAbstractButton*>(QLatin1String(name));
}

QLabel* label(QWidget* holder, const char* name)
{
    return holder->findChild<QLabel*>(QLatin1String(name));
}

const QString aminaKey = QStringLiteral("A1B2C3D4").repeated(8);

/** The JPEG of the vectors that is only a frame header of 15000 by 20000: a size, and no picture. */
QByteArray headerOnlyJpeg()
{
    for (const QJsonValue& item : vectors().value(QStringLiteral("jpeg_sizes")).toArray()) {
        const QJsonObject one = item.toObject();
        if (one.value(QStringLiteral("size")).toArray().size() == 2
            && one.value(QStringLiteral("size")).toArray().at(0).toInt() == 15000) {
            return QByteArray::fromBase64(one.value(QStringLiteral("base64")).toString().toLatin1());
        }
    }
    return QByteArray();
}

/** A person's colours per side, every seed set: with every text setting, a look too large for a code. */
AppearanceDocument::Colours coloursPerSide()
{
    AppearanceDocument::Colours colours;
    colours.base = QStringLiteral("contrast");
    colours.light.insert(QStringLiteral("accent"), QStringLiteral("#123456"));
    colours.light.insert(QStringLiteral("bubble-own"), QStringLiteral("#d9efea"));
    colours.light.insert(QStringLiteral("bubble-other"), QStringLiteral("#ffffff"));
    colours.light.insert(QStringLiteral("ground"), QStringLiteral("#f2f3f5"));
    colours.dark.insert(QStringLiteral("accent"), QStringLiteral("#6699cc"));
    colours.dark.insert(QStringLiteral("bubble-own"), QStringLiteral("#163836"));
    colours.dark.insert(QStringLiteral("bubble-other"), QStringLiteral("#1c222a"));
    colours.dark.insert(QStringLiteral("ground"), QStringLiteral("#0d1014"));
    return colours;
}
} // namespace

class TestAirAppearanceExchange : public QObject
{
    Q_OBJECT
public:
    explicit TestAirAppearanceExchange(const QString& home_)
        : home{home_}
    {
    }

private slots:
    void initTestCase();
    void init();
    void cleanup();
    void theRowsStandAboveRestoreAndOpenTheirPages();
    void includeMyPhotoIsOfferedOnlyForAPhotoHereAndOffEachTime();
    void aSavedFileReadsBackToTheLookInForce();
    void aSavedFileCarriesThePhotoOnlyWhenIncluded();
    void aFileThatCannotBeWrittenSaysSo();
    void theCodeOrTheLineOfALookTooLargeForIt();
    void copyLinkPutsTheLinkOnTheClipboardOfTheTest();
    void aFileOpensThePreviewAndOnlyApplyWritesIt();
    void applyReplacesTheLookAndKeepsTheInterfaceSize();
    void aPhotoThatTravelledIsWrittenCleanAndTheOldOneSwept();
    void aPhotoThatDidNotTravelKeepsTheWallpaper();
    void aPersonsColoursWarnAndApplyWaitsForFix();
    void aRefusedFileSaysItsWords();
    void aPastedLinkOfAnAppearanceOpensThePreview();
    void aPastedLinkOfAPersonGoesToTheRouter();
    void textWithoutALinkSaysSo();
    void aCodeOfTheCameraIsReadAsALinkPasted();
    void cancelBackAndLeavingWriteNothing();
    void theRouterGivesKindAToItsReaderNowOrLater();
    void nothingIsLoggedWithAPathANameOrALink();
    void exchangeShots();

private:
    void openAppearance();
    AirExportPage* openExport();
    AirImportPage* openImport();
    /** A photo of the wallpaper of every chat, written as Apply of stage 3 writes it: its id. */
    QString storePhoto(const QString& folder);
    void settle(QWidget* pane) const;

    const QString home;
    QuietMessages messages;
    StillProfileInfo info;
    std::unique_ptr<Settings> settings;
    std::unique_ptr<AirLocal> local;
    std::unique_ptr<AirSettingsPage> page;
    std::unique_ptr<Style> style;
    QStringList copied;
    QString savedTo;
};

void TestAirAppearanceExchange::initTestCase()
{
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        QSKIP("The settings would not stay in the test's home");
    }
    QVERIFY(QDir().mkpath(folder));
    Q_INIT_RESOURCE(translations);
    AirStyle::installFonts();
}

void TestAirAppearanceExchange::init()
{
    Translator::translate(QStringLiteral("en"));
    settings.reset(new Settings(messages));
    local.reset(new AirLocal(*settings));
    style.reset(new Style());
    AirStyle::instance().follow(*settings, *style, nullptr);
    settings->setThemeMode(Settings::ThemeMode::Light);
    page.reset(new AirSettingsPage(*settings, nullptr, info, *local, nullptr, nullptr));
    page->copyText = [this](const QString& text) { copied.append(text); };
    page->resize(960, 900);
    page->show();
    copied.clear();
    savedTo.clear();
    // Nothing of the system: the open dialog and the system's mode stand in.
    page->importAppearance()->pickFile = [](QWidget*, const QString&) { return QString(); };
    page->importAppearance()->systemDark = [] { return false; };
}

void TestAirAppearanceExchange::cleanup()
{
    page.reset();
    AirStyle::instance().endPreview(false);
    AirStyle::instance().setPalette(AirTokens::Theme::Air, false);
    local.reset();
    settings.reset();
    style.reset();
    Translator::translate(QStringLiteral("en"));
}

void TestAirAppearanceExchange::settle(QWidget* pane) const
{
    QElapsedTimer clock;
    clock.start();
    while (pane && pane->graphicsEffect() && clock.elapsed() < 3000) {
        QTest::qWait(20);
    }
}

void TestAirAppearanceExchange::openAppearance()
{
    page->showSection(AirSettingsPage::Section::Appearance);
    settle(page->findChild<QWidget*>(QStringLiteral("settingsPane_appearance")));
}

AirExportPage* TestAirAppearanceExchange::openExport()
{
    openAppearance();
    button(page.get(), "settingsExportAppearance")->click();
    QCoreApplication::processEvents();
    settle(page->exportAppearance());
    return page->exportAppearance();
}

AirImportPage* TestAirAppearanceExchange::openImport()
{
    openAppearance();
    button(page.get(), "settingsImportAppearance")->click();
    QCoreApplication::processEvents();
    settle(page->importAppearance());
    return page->importAppearance();
}

QString TestAirAppearanceExchange::storePhoto(const QString& folder)
{
    settings->openWallpaperPhotos(folder, QStringLiteral("test.tox"));
    QImage picture(640, 480, QImage::Format_RGB32);
    picture.fill(QColor(0x5a, 0x7d, 0x9a));
    const QByteArray jpeg = Air::Photo::encode(picture);
    Wallpaper::Entry entry;
    entry.kind = Wallpaper::Kind::Photo;
    entry.photo = Air::Photo::newId();
    entry.dimLight = 0.1;
    entry.dimDark = 0.4;
    entry.blur = 3;
    entry.samples = Air::Photo::pictureSamples(picture);
    if (!settings->setChatWallpaperPhoto(QString(), entry, jpeg)) {
        return QString();
    }
    return entry.photo;
}

/** The two rows above Restore default appearance, in this order; each opens its page, and Back comes back. */
void TestAirAppearanceExchange::theRowsStandAboveRestoreAndOpenTheirPages()
{
    openAppearance();
    QWidget* const appearance = page->findChild<QWidget*>(QStringLiteral("settingsPane_appearance"));
    QVERIFY(appearance);
    QAbstractButton* const exportRow = button(appearance, "settingsExportAppearance");
    QAbstractButton* const importRow = button(appearance, "settingsImportAppearance");
    QAbstractButton* const restore = button(appearance, "settingsRestoreAppearance");
    QVERIFY(exportRow && importRow && restore);
    QCOMPARE(exportRow->text(), QStringLiteral("Export appearance"));
    QCOMPARE(importRow->text(), QStringLiteral("Import appearance"));
    const auto top = [appearance](QWidget* widget) { return widget->mapTo(appearance, QPoint()).y(); };
    QVERIFY(top(exportRow) < top(importRow));
    QVERIFY(top(importRow) < top(restore));

    AirExportPage* const exporting = openExport();
    QVERIFY(exporting->isVisible());
    QStringList words;
    for (const QLabel* const one : exporting->findChildren<QLabel*>()) {
        words.append(one->text());
    }
    QVERIFY(words.contains(QStringLiteral("Export appearance")));
    button(exporting, "exportBack")->click();
    QTRY_VERIFY(!exporting->isVisible());
    AirImportPage* const importing = openImport();
    QVERIFY(importing->isVisible());
    QVERIFY(button(importing, "importChooseFile")->isVisible());
    QCOMPARE(button(importing, "importChooseFile")->text(), QStringLiteral("Choose a file"));
    QCOMPARE(button(importing, "importPasted")->text(), QStringLiteral("Import"));
    button(importing, "importBack")->click();
    QTRY_VERIFY(!importing->isVisible());
}

void TestAirAppearanceExchange::includeMyPhotoIsOfferedOnlyForAPhotoHereAndOffEachTime()
{
    QTemporaryDir photos;
    QVERIFY(photos.isValid());
    AirExportPage* exporting = openExport();
    QWidget* const row = exporting->findChild<QWidget*>(QStringLiteral("exportPhotoRow"));
    // No photo: not offered.
    QVERIFY(!exporting->offersPhoto());
    QVERIFY(!row->isVisible());
    const QString folder = photos.filePath(QStringLiteral("wallpapers/") + aminaKey);
    const QString id = storePhoto(folder);
    QVERIFY(!id.isEmpty());
    button(exporting, "exportBack")->click();
    exporting = openExport();
    QVERIFY(exporting->offersPhoto());
    QVERIFY(row->isVisible());
    const qint64 bytes = QFileInfo(QDir(folder).filePath(Air::Photo::fileName(id))).size();
    const QLabel* const words = row->findChild<QLabel*>();
    QCOMPARE(words->text(), QStringLiteral("Include my photo (%1)")
                                .arg(AirStrings::byteSizeText(bytes, Translator::locale())));
    auto* const toggle = exporting->findChild<AirSwitch*>(QStringLiteral("exportIncludePhoto"));
    QVERIFY(!toggle->isChecked());
    QVERIFY(!exporting->includesPhoto());
    const QJsonObject kept{{QStringLiteral("kind"), QStringLiteral("photo")}};
    QCOMPARE(exporting->look().value(QStringLiteral("background")).toObject(), kept);
    toggle->click();
    QVERIFY(exporting->includesPhoto());
    const QJsonObject included = exporting->look().value(QStringLiteral("background")).toObject();
    QCOMPARE(included.value(QStringLiteral("blur")).toInt(), 3);
    QCOMPARE(included.value(QStringLiteral("dim")).toObject().value(QStringLiteral("dark")).toDouble(), 0.4);
    // Off again the next time the page opens.
    button(exporting, "exportBack")->click();
    exporting = openExport();
    QVERIFY(!toggle->isChecked());
    QVERIFY(!exporting->includesPhoto());
    // The photo's file gone: not offered.
    QVERIFY(QFile::remove(QDir(folder).filePath(Air::Photo::fileName(id))));
    button(exporting, "exportBack")->click();
    exporting = openExport();
    QVERIFY(!exporting->offersPhoto());
    QVERIFY(!row->isVisible());
    settings->setChatWallpaper(Wallpaper::Entry());
}

void TestAirAppearanceExchange::aSavedFileReadsBackToTheLookInForce()
{
    QTemporaryDir folder;
    QVERIFY(folder.isValid());
    settings->setAppearanceTheme(QStringLiteral("emerald"));
    settings->setBlackBackground(true);
    settings->setThemeMode(Settings::ThemeMode::Dark);
    settings->setCompactLayout(false);
    AppearanceDocument::Text text;
    text.messageSize = 1.25;
    text.heavier = true;
    settings->setMessageText(text);
    AirExportPage* const exporting = openExport();
    QString asked;
    QString filter;
    exporting->askPath = [&](QWidget*, const QString&, const QString& path, const QString& kind) {
        asked = path;
        filter = kind;
        return folder.filePath(QStringLiteral("chosen.khandaq-appearance"));
    };
    button(exporting, "exportSaveFile")->click();
    // The name of the date, in the home folder; the filter of the contract.
    QCOMPARE(QFileInfo(asked).fileName(), Exchange::fileName(QDate::currentDate()));
    QCOMPARE(filter, QStringLiteral("Khandaq appearance (*.khandaq-appearance)"));
    const Exchange::Read back = Exchange::readFile(folder.filePath(QStringLiteral("chosen.khandaq-appearance")));
    QVERIFY2(back.ok, qPrintable(back.code));
    QCOMPARE(back.look, Exchange::lookOf(settings->getAppearanceForExport(), false));
    QCOMPARE(back.look.value(QStringLiteral("theme")).toString(), QStringLiteral("emerald"));
    QCOMPARE(back.look.value(QStringLiteral("mode")).toString(), QStringLiteral("dark"));
    QCOMPARE(back.look.value(QStringLiteral("black")).toBool(), true);
    QCOMPARE(back.look.value(QStringLiteral("density")).toString(), QStringLiteral("regular"));
    QCOMPARE(back.look.value(QStringLiteral("type")).toObject().value(QStringLiteral("message")).toDouble(), 1.25);
    // The desktop's document holds no interface size: none travels.
    QVERIFY(!back.look.value(QStringLiteral("type")).toObject().contains(QStringLiteral("interface")));
    QVERIFY(back.picture.isEmpty());
    // The toast says so.
    QTRY_VERIFY(page->findChild<AirToast*>());
    // Cancelling the dialog writes nothing.
    exporting->askPath = [](QWidget*, const QString&, const QString&, const QString&) { return QString(); };
    QVERIFY(QFile::remove(folder.filePath(QStringLiteral("chosen.khandaq-appearance"))));
    button(exporting, "exportSaveFile")->click();
    QVERIFY(QDir(folder.path()).entryList(QDir::Files).isEmpty());
}

void TestAirAppearanceExchange::aSavedFileCarriesThePhotoOnlyWhenIncluded()
{
    QTemporaryDir photos;
    QVERIFY(photos.isValid());
    const QString folder = photos.filePath(QStringLiteral("wallpapers/") + aminaKey);
    const QString id = storePhoto(folder);
    QVERIFY(!id.isEmpty());
    QFile stored(QDir(folder).filePath(Air::Photo::fileName(id)));
    QVERIFY(stored.open(QIODevice::ReadOnly));
    const QByteArray storedBytes = stored.readAll();
    AirExportPage* const exporting = openExport();
    const QString path = photos.filePath(QStringLiteral("look.khandaq-appearance"));
    exporting->askPath = [&path](QWidget*, const QString&, const QString&, const QString&) { return path; };
    exporting->saveFile();
    Exchange::Read back = Exchange::readFile(path);
    QVERIFY(back.ok);
    QVERIFY(back.picture.isEmpty());
    QVERIFY(Exchange::photoKept(back.look));
    exporting->setIncludePhoto(true);
    exporting->saveFile();
    back = Exchange::readFile(path);
    QVERIFY(back.ok);
    QCOMPARE(back.picture, storedBytes);
    QVERIFY(Exchange::photoTravelled(back.look));
    // The link never holds the photo.
    QVERIFY(Exchange::photoKept(Exchange::readLink(exporting->link()).look));
    settings->setChatWallpaper(Wallpaper::Entry());
}

void TestAirAppearanceExchange::aFileThatCannotBeWrittenSaysSo()
{
    QTemporaryDir folder;
    QVERIFY(folder.isValid());
    AirExportPage* const exporting = openExport();
    // A folder that is not there.
    const QString path = folder.filePath(QStringLiteral("none/at/all.khandaq-appearance"));
    exporting->askPath = [&path](QWidget*, const QString&, const QString&, const QString&) { return path; };
    exporting->saveFile();
    QTRY_VERIFY(page->window()->findChild<AirDialog*>());
    QVERIFY(!QFile::exists(path));
}

void TestAirAppearanceExchange::theCodeOrTheLineOfALookTooLargeForIt()
{
    AirExportPage* exporting = openExport();
    QVERIFY(exporting->offersCode());
    QVERIFY(button(exporting, "exportShowCode")->isVisible());
    QVERIFY(!label(exporting, "exportTooLargeForCode")->isVisible());
    QCOMPARE(button(exporting, "exportShowCode")->text(), QStringLiteral("Show code"));
    button(exporting, "exportShowCode")->click();
    AirDialog* dialog = nullptr;
    QTRY_VERIFY((dialog = page->window()->findChild<AirDialog*>(QStringLiteral("exportCodeDialog"))) != nullptr);
    auto* const card = dialog->findChild<AirQrCard*>(QStringLiteral("exportCodeCard"));
    QVERIFY(card);
    // The code of the link at error correction M, byte mode.
    QCOMPARE(card->code().side, Air::qrModules(exporting->link()).side);
    QVERIFY(card->code().side > 0);
    dialog->cancel();
    QTRY_VERIFY(!page->window()->findChild<AirDialog*>(QStringLiteral("exportCodeDialog")));
    button(exporting, "exportBack")->click();

    // A person's colours per side with every text setting: about 710 characters, above the code's 660.
    settings->applyAppearanceColours(coloursPerSide());
    Wallpaper::Entry dunes;
    dunes.kind = Wallpaper::Kind::Pattern;
    dunes.pattern = Wallpaper::Pattern::Dunes;
    dunes.intensity = 0.45;
    dunes.scale = 0.8;
    dunes.brightness = 0.1;
    settings->setChatWallpaper(dunes);
    settings->setBlackBackground(true);
    AppearanceDocument::Text text;
    text.messageSize = 1.75;
    text.heavier = true;
    text.spacing = Air::TypeScale::Spacing::Compact;
    text.latin = QStringLiteral("system");
    text.arabic = QStringLiteral("system");
    settings->setMessageText(text);
    exporting = openExport();
    QVERIFY2(exporting->link().size() > AirTokens::Exchange::linkQrMaxChars,
             qPrintable(QString::number(exporting->link().size())));
    QVERIFY(!exporting->offersCode());
    QVERIFY(!button(exporting, "exportShowCode")->isVisible());
    QLabel* const line = label(exporting, "exportTooLargeForCode");
    QVERIFY(line->isVisible());
    QCOMPARE(line->text(), QStringLiteral("This appearance is too large for a code. Export it as a file."));
    // Copy link is offered whatever its length.
    QVERIFY(button(exporting, "exportCopyLink")->isVisible());
    exporting->showCode();
    QCoreApplication::processEvents();
    QVERIFY(!page->window()->findChild<AirDialog*>(QStringLiteral("exportCodeDialog")));
}

void TestAirAppearanceExchange::copyLinkPutsTheLinkOnTheClipboardOfTheTest()
{
    AirExportPage* const exporting = openExport();
    QCOMPARE(button(exporting, "exportCopyLink")->text(), QStringLiteral("Copy link"));
    button(exporting, "exportCopyLink")->click();
    QCOMPARE(copied, QStringList{exporting->link()});
    QVERIFY(exporting->link().startsWith(QStringLiteral("https://khandaq.org/a#1.")));
    QVERIFY(Exchange::readLink(copied.first()).ok);
    QTRY_VERIFY(page->findChild<AirToast*>());
}

void TestAirAppearanceExchange::aFileOpensThePreviewAndOnlyApplyWritesIt()
{
    QTemporaryDir folder;
    QVERIFY(folder.isValid());
    const QJsonObject look = phoneLook();
    QVERIFY(!look.isEmpty());
    const QString path = writeFile(QDir(folder.path()), QStringLiteral("any name"), Exchange::fileBytes(look));
    AirImportPage* const importing = openImport();
    importing->pickFile = [&path](QWidget*, const QString& title) {
        return title == QLatin1String("Import appearance") ? path : QString();
    };
    const QByteArray before = settings->getAppearanceDocument();
    button(importing, "importChooseFile")->click();
    QVERIFY(waitFor(importing));
    QVERIFY(importing->isPreviewing());
    QCOMPARE(settings->getAppearanceDocument(), before);
    // The preview in the look: Sand on its dark side, black; compact; the message size of the look.
    AirAppearancePreview* const preview = importing->preview();
    QVERIFY(preview->isVisible());
    QVERIFY(preview->drawsDark());
    QCOMPARE(preview->palette()[static_cast<size_t>(AirTokens::Color::ChatGround)],
             AirTokens::palettes[static_cast<int>(AirTokens::Theme::Sand)][static_cast<int>(AirTokens::Side::Black)]
                                [static_cast<int>(AirTokens::Color::ChatGround)]);
    QVERIFY(preview->drawsCompact());
    QCOMPARE(preview->wallpaper().kind, Wallpaper::Kind::Pattern);
    QCOMPARE(preview->wallpaper().pattern, Wallpaper::Pattern::Khatam);
    QVERIFY(preview->messageFont().pixelSize() > 0 || preview->messageFont().pointSizeF() > 0);
    QCOMPARE(importing->noticeLines(),
             QStringList{QStringLiteral(
                 "Apply replaces your theme, colours, wallpaper and text settings. Wallpapers of single chats stay.")});
    QVERIFY(label(importing, "importReplaces")->isVisible());
    QVERIFY(!label(importing, "importPhotoNotIncluded")->isVisible());
    QVERIFY(importing->warningLines().isEmpty());
    QVERIFY(button(importing, "importApply")->isEnabled());
    // Nothing written while it is shown, whatever the time.
    QTest::qWait(200);
    QCOMPARE(settings->getAppearanceDocument(), before);
    button(importing, "importApply")->click();
    QTRY_VERIFY(!importing->isVisible());
    QCOMPARE(settings->getAppearanceTheme(), QStringLiteral("sand"));
    QVERIFY(settings->getBlackBackground());
    QCOMPARE(settings->getThemeMode(), Settings::ThemeMode::Dark);
    QVERIFY(settings->getCompactLayout());
    QCOMPARE(settings->getChatWallpaper().pattern, Wallpaper::Pattern::Khatam);
    QCOMPARE(settings->getMessageText().messageSize, 1.1);
    QVERIFY(settings->getMessageText().heavier);
    QCOMPARE(settings->getMessageText().arabic, QStringLiteral("naskh"));
}

void TestAirAppearanceExchange::applyReplacesTheLookAndKeepsTheInterfaceSize()
{
    // A document with keys of a newer version, a chat's own wallpaper and a person's colours.
    AppearanceDocument::Colours rose;
    rose.base = QStringLiteral("rose");
    rose.light.insert(QStringLiteral("accent"), QStringLiteral("#00aa00"));
    settings->applyAppearanceColours(rose);
    Wallpaper::Entry radial;
    radial.kind = Wallpaper::Kind::Gradient;
    radial.gradient = Wallpaper::Gradient::Radial;
    settings->setChatWallpaperOf(aminaKey, radial);
    const QJsonObject chats = documentOf(*settings).value(QStringLiteral("chats")).toObject();
    QVERIFY(!chats.isEmpty());
    AirImportPage* const importing = openImport();
    importing->previewLook(phoneLook());
    QVERIFY(importing->isPreviewing());
    importing->apply();
    const QJsonObject written = documentOf(*settings);
    // The look as a whole: the colours gone with an authored theme, the per-chat map kept, no interface size.
    QCOMPARE(written.value(QStringLiteral("theme")).toString(), QStringLiteral("sand"));
    QVERIFY(!written.contains(QStringLiteral("custom")));
    QCOMPARE(written.value(QStringLiteral("chats")).toObject(), chats);
    QVERIFY(!written.value(QStringLiteral("type")).toObject().contains(QStringLiteral("interface")));
    QJsonObject expected;
    QVERIFY(Exchange::applyLook(written, Exchange::withoutInterface(phoneLook()), QString(), QJsonArray(), &expected));
    QCOMPARE(written, expected);
}

void TestAirAppearanceExchange::aPhotoThatTravelledIsWrittenCleanAndTheOldOneSwept()
{
    QTemporaryDir photos;
    QVERIFY(photos.isValid());
    const QString folder = photos.filePath(QStringLiteral("wallpapers/") + aminaKey);
    const QString old = storePhoto(folder);
    QVERIFY(!old.isEmpty());
    // A file with a photo that carries EXIF, an ICC profile and a comment: taken, and encoded again.
    QJsonObject look = phoneLook();
    look.insert(QStringLiteral("background"),
                parse(R"({"kind":"photo","dim":{"light":0.05,"dark":0.4},"blur":6})"));
    const QByteArray exif = vectorJpeg("exif");
    QVERIFY(!Air::Photo::jpegIsClean(exif));
    const QString path = writeFile(QDir(photos.path()), QStringLiteral("with photo"), Exchange::fileBytes(look, exif));
    AirImportPage* const importing = openImport();
    importing->pickFile = [&path](QWidget*, const QString&) { return path; };
    importing->chooseFile();
    QVERIFY(waitFor(importing));
    QVERIFY(importing->isPreviewing());
    QCOMPARE(importing->preview()->wallpaper().kind, Wallpaper::Kind::Photo);
    QCOMPARE(importing->preview()->wallpaper().blur, 6);
    QVERIFY(!label(importing, "importPhotoNotIncluded")->isVisible());
    QCOMPARE(QDir(folder).entryList(QDir::Files), QStringList{Air::Photo::fileName(old)});
    importing->apply();
    QVERIFY(importing->isBusy());
    QVERIFY(waitFor(importing));
    const QJsonObject background = documentOf(*settings).value(QStringLiteral("background")).toObject();
    const QString id = background.value(QStringLiteral("photo")).toString();
    QVERIFY(Air::Photo::isId(id));
    QVERIFY(id != old);
    QCOMPARE(background.value(QStringLiteral("blur")).toInt(), 6);
    QCOMPARE(background.value(QStringLiteral("dim")).toObject().value(QStringLiteral("light")).toDouble(), 0.05);
    QCOMPARE(Wallpaper::storedSamples(background).size(), 2);
    // The new file, clean; the sweep takes the one it replaced.
    QTRY_COMPARE(QDir(folder).entryList(QDir::Files), QStringList{Air::Photo::fileName(id)});
    QFile file(QDir(folder).filePath(Air::Photo::fileName(id)));
    QVERIFY(file.open(QIODevice::ReadOnly));
    const QByteArray bytes = file.readAll();
    QVERIFY2(Air::Photo::jpegIsClean(bytes), qPrintable(Air::Photo::jpegMarkers(bytes).join(QLatin1Char(' '))));
    QVERIFY(bytes.size() <= AirTokens::Backgrounds::photoMostBytes);
    settings->setChatWallpaper(Wallpaper::Entry());
}

void TestAirAppearanceExchange::aPhotoThatDidNotTravelKeepsTheWallpaper()
{
    QTemporaryDir photos;
    QVERIFY(photos.isValid());
    const QString folder = photos.filePath(QStringLiteral("wallpapers/") + aminaKey);
    const QString old = storePhoto(folder);
    QVERIFY(!old.isEmpty());
    const QJsonObject storedBefore = documentOf(*settings).value(QStringLiteral("background")).toObject();
    QJsonObject look = phoneLook();
    look.insert(QStringLiteral("background"), parse(R"({"kind":"photo"})"));
    AirImportPage* const importing = openImport();
    importing->previewLook(look);
    QVERIFY(label(importing, "importPhotoNotIncluded")->isVisible());
    QCOMPARE(importing->noticeLines().value(1), QStringLiteral("The photo is not included: your wallpaper stays as it is."));
    // The device's own photo under the preview, read off the main thread.
    QCOMPARE(importing->preview()->wallpaper().photo, old);
    importing->apply();
    const QJsonObject written = documentOf(*settings);
    QCOMPARE(written.value(QStringLiteral("background")).toObject(), storedBefore);
    QCOMPARE(written.value(QStringLiteral("theme")).toString(), QStringLiteral("sand"));
    QTest::qWait(100);
    QCOMPARE(QDir(folder).entryList(QDir::Files), QStringList{Air::Photo::fileName(old)});
    settings->setChatWallpaper(Wallpaper::Entry());
}

void TestAirAppearanceExchange::aPersonsColoursWarnAndApplyWaitsForFix()
{
    // Our bubble in a grey no ink reads on, on both sides: unreadable, Fix only, and Apply waits.
    const QJsonObject look =
        parse(R"({"mode":"light","theme":"custom","black":false,"custom":{"base":"air","bubble-own":"#777777"},
                  "background":{"kind":"none"},"type":{"message":1,"weight":"regular","spacing":"normal",
                  "families":{"latin":"plex","arabic":"plex"}}})");
    AirImportPage* const importing = openImport();
    importing->previewLook(look);
    QVERIFY(importing->applyWaits());
    QVERIFY(!button(importing, "importApply")->isEnabled());
    QVERIFY(label(importing, "importWaits")->isVisible());
    QCOMPARE(importing->warningLines().size(), 1);
    QVERIFY(button(importing, "coloursFix"));
    QVERIFY(!button(importing, "coloursKeep"));
    const QByteArray before = settings->getAppearanceDocument();
    importing->apply();
    QCOMPARE(settings->getAppearanceDocument(), before);
    button(importing, "coloursFix")->click();
    QTRY_VERIFY(!importing->applyWaits());
    QVERIFY(importing->warningLines().isEmpty());
    QVERIFY(button(importing, "importApply")->isEnabled());
    const QJsonObject fixed = importing->look().value(QStringLiteral("custom")).toObject();
    QCOMPARE(fixed.value(QStringLiteral("light")).toObject().value(QStringLiteral("bubble-own")).toString(),
             QStringLiteral("#ababab"));
    QCOMPARE(fixed.value(QStringLiteral("dark")).toObject().value(QStringLiteral("bubble-own")).toString(),
             QStringLiteral("#494949"));
    button(importing, "importApply")->click();
    QCOMPARE(settings->getAppearanceTheme(), QStringLiteral("custom"));
    QCOMPARE(settings->getAppearanceColours().light.value(QStringLiteral("bubble-own")), QStringLiteral("#ababab"));
    // A warning that is not blocking has Keep, and Apply does not wait for it: on the tokens of the kit v2
    // #909090 is hard to read on both sides (derive.custom_palette), where #808080 now cannot be read by day.
    const QJsonObject hard =
        parse(R"({"theme":"custom","custom":{"base":"air","bubble-own":"#909090"},"type":{}})");
    AirImportPage* const again = openImport();
    QJsonObject full = look;
    full.insert(QStringLiteral("custom"), hard.value(QStringLiteral("custom")));
    again->previewLook(full);
    QVERIFY(!again->warningLines().isEmpty());
    QVERIFY(!again->applyWaits());
    QVERIFY(button(again, "coloursKeep"));
    button(again, "coloursKeep")->click();
    QTRY_VERIFY(again->warningLines().isEmpty());
}

void TestAirAppearanceExchange::aRefusedFileSaysItsWords()
{
    QTemporaryDir folder;
    QVERIFY(folder.isValid());
    const QDir dir(folder.path());
    const struct
    {
        QByteArray bytes;
        const char* words;
    } cases[] = {
        {QByteArray("theme = air"), "This appearance is damaged and cannot be imported."},
        {QByteArray(R"({"format":"khandaq-profile","version":1})"), "This is not a Khandaq appearance file."},
        {QByteArray(R"({"format":"khandaq-appearance","version":2})"),
         "This appearance was made by a newer Khandaq. Update the app to import it."},
        {QByteArray(R"({"format":"khandaq-appearance","version":1,"theme":"neon"})"),
         "This appearance was made by a newer Khandaq. Update the app to import it."},
        {QByteArray(R"({"format":"khandaq-appearance","version":1,"background":{"kind":"photo"},"picture":"AAAA"})"),
         "The photo in this file could not be opened."},
        {QByteArray(R"({"format":"khandaq-appearance","version":1})")
             + QByteArray(AirTokens::Exchange::fileMaxBytes, ' '),
         "This file is too large to be a Khandaq appearance."},
        // A JPEG whose frame header gives a size, and nothing after it to decode: refused when it is decoded.
        {QByteArray(R"({"format":"khandaq-appearance","version":1,"background":{"kind":"photo","dim":0.2,"blur":0},)")
             + QByteArray(R"("picture":")") + headerOnlyJpeg().toBase64() + QByteArray(R"("})"),
         "The photo in this file could not be opened."},
    };
    AirImportPage* const importing = openImport();
    const QByteArray before = settings->getAppearanceDocument();
    int index = 0;
    for (const auto& one : cases) {
        const QString path = writeFile(dir, QStringLiteral("refused-%1").arg(index++), one.bytes);
        importing->pickFile = [&path](QWidget*, const QString&) { return path; };
        importing->chooseFile();
        QVERIFY(waitFor(importing));
        QVERIFY(!importing->isPreviewing());
        QCOMPARE(importing->refusalText(), QLatin1String(one.words));
        QVERIFY(label(importing, "importRefusal")->isVisible());
        QCOMPARE(label(importing, "importRefusal")->text(), QLatin1String(one.words));
        QCOMPARE(settings->getAppearanceDocument(), before);
    }
    // In Russian, the words of the contract.
    Translator::translate(QStringLiteral("ru"));
    const QString path = writeFile(dir, QStringLiteral("ru"), QByteArray("[1, 2]"));
    importing->pickFile = [&path](QWidget*, const QString&) { return path; };
    importing->chooseFile();
    QVERIFY(waitFor(importing));
    QCOMPARE(importing->refusalText(), QStringLiteral("Это не файл оформления Khandaq."));
}

void TestAirAppearanceExchange::aPastedLinkOfAnAppearanceOpensThePreview()
{
    const QString link = Exchange::linkOf(phoneLook());
    AirImportPage* const importing = openImport();
    QSignalSpy opened(importing, &AirImportPage::linkOpened);
    QSignalSpy refused(importing, &AirImportPage::linkRefused);
    const QByteArray before = settings->getAppearanceDocument();
    importing->linkField()->setText(QStringLiteral("Look: «") + link + QStringLiteral("» from my phone"));
    button(importing, "importPasted")->click();
    QVERIFY(importing->isPreviewing());
    QCOMPARE(opened.count(), 0);
    QCOMPARE(refused.count(), 0);
    // A link never carries the interface size of the desktop, nor a photo; nothing written until Apply.
    QCOMPARE(importing->look(), Exchange::readLink(link).look);
    QCOMPARE(settings->getAppearanceDocument(), before);
    importing->apply();
    QCOMPARE(settings->getAppearanceTheme(), QStringLiteral("sand"));

    // A link of an appearance whose look is refused: the link's error screen, "update" for a newer one.
    AirImportPage* const again = openImport();
    QSignalSpy refusedAgain(again, &AirImportPage::linkRefused);
    const QString payload = QString::fromLatin1(
        QByteArray(R"({"theme":"neon"})").toBase64(QByteArray::Base64UrlEncoding | QByteArray::OmitTrailingEquals));
    const QString before2 = QStringLiteral("1.") + payload;
    again->linkField()->setText(QStringLiteral("https://khandaq.org/a#") + before2 + QLatin1Char('.')
                                + Links::linkCheck(QStringLiteral("a"), before2));
    again->importPasted();
    QCOMPARE(refusedAgain.count(), 1);
    QCOMPARE(refusedAgain.first().first().toString(), QStringLiteral("update"));
    QVERIFY(!again->isPreviewing());
}

void TestAirAppearanceExchange::aPastedLinkOfAPersonGoesToTheRouter()
{
    const QString person = QStringLiteral(
        "https://khandaq.org/u#1.112C80E4A4C4B233B013958343C1D6068127EF7D1ED4D1B5AA60E6A3035293080BADF00DB16A.0JjRgdCw.03F8C1");
    AirImportPage* const importing = openImport();
    QSignalSpy opened(page.get(), &AirSettingsPage::linkOpened);
    importing->linkField()->setText(person);
    importing->importPasted();
    QCOMPARE(opened.count(), 1);
    QCOMPARE(opened.first().first().toString(), person);
    QVERIFY(!importing->isPreviewing());
    QVERIFY(importing->refusalText().isEmpty());
    // A damaged link of an appearance (its check) goes there too: the router says why.
    const QString link = Exchange::linkOf(phoneLook());
    importing->linkField()->setText(link.left(link.size() - 6) + QStringLiteral("000000"));
    importing->importPasted();
    QCOMPARE(opened.count(), 2);
}

void TestAirAppearanceExchange::textWithoutALinkSaysSo()
{
    AirImportPage* const importing = openImport();
    QSignalSpy opened(importing, &AirImportPage::linkOpened);
    importing->linkField()->setText(QStringLiteral("no link here, only words"));
    importing->importPasted();
    QCOMPARE(opened.count(), 0);
    QCOMPARE(importing->refusalText(), QStringLiteral("This is not a Khandaq link."));
    QVERIFY(label(importing, "importRefusal")->isVisible());
}

void TestAirAppearanceExchange::aCodeOfTheCameraIsReadAsALinkPasted()
{
    // KHANDAQ (APP-07): Scan QR under Paste a link, the menu of New contact's; Camera with a camera of
    // the test.
    PictureCameraKit::PictureCamera camera;
    AirQrCamera::Camera given;
    given.source = &camera;
    given.present = [] { return true; };
    AirQrCamera::setCamera(given);
    MediaAccess::setSystemForTests([](MediaAccess::Device) { return MediaAccess::State::Granted; },
                                   [](MediaAccess::Device) { return true; });
    const auto restore = qScopeGuard([] {
        AirQrCamera::setCamera(AirQrCamera::Camera());
        MediaAccess::setSystemForTests(nullptr, nullptr);
    });
    // A code as a camera sees it: on a grey ground.
    const auto pictureOf = [](const QString& text) {
        const QImage code = Air::qrImage(Air::qrModules(text), 3);
        QImage frame(code.width() + 96, code.height() + 64, QImage::Format_RGB888);
        frame.fill(QColor(0x80, 0x80, 0x80));
        QPainter painter(&frame);
        painter.drawImage(48, 32, code);
        return frame;
    };
    QImage nothing(640, 480, QImage::Format_RGB888);
    nothing.fill(QColor(0x5a, 0x7d, 0x9a));
    // As a camera does: the same picture ten times a second, until what it shows was read (or 8 s).
    const auto film = [&camera](const QImage& picture, const std::function<bool()>& seen) {
        QElapsedTimer clock;
        clock.start();
        while (!seen() && clock.elapsed() < 8000) {
            camera.push(picture);
            QTest::qWait(100);
        }
        return seen();
    };

    const QString link = Exchange::linkOf(phoneLook());
    QVERIFY(Exchange::qrOffered(link));
    AirImportPage* const importing = openImport();
    auto* const qr = importing->findChild<AirQrButton*>(QStringLiteral("importQr"));
    QVERIFY(qr);
    QVERIFY(qr->isVisible());
    QSignalSpy opened(page.get(), &AirSettingsPage::linkOpened);
    const QByteArray before = settings->getAppearanceDocument();
    const QStringList texts = PictureCameraKit::chooseCamera(qr);
    QCOMPARE(texts.value(0), AirStrings::text(AirStrings::Text::QrFromCamera));
    QCOMPARE(camera.subscribers, 1);
    // A picture without a code reads on; the code of a look opens its preview, as the link pasted
    // does, and the camera closes. Nothing is written until Apply.
    for (int i = 0; i < 5; ++i) {
        camera.push(nothing);
        QTest::qWait(100);
    }
    QCOMPARE(camera.subscribers, 1);
    QVERIFY(film(pictureOf(link), [importing] { return importing->isPreviewing(); }));
    QCOMPARE(camera.subscribers, 0);
    QCOMPARE(importing->look(), Exchange::readLink(link).look);
    QCOMPARE(opened.count(), 0);
    QCOMPARE(settings->getAppearanceDocument(), before);

    // A person's code goes to the router, as a person's link pasted does.
    const QString id = QStringLiteral(
        "112C80E4A4C4B233B013958343C1D6068127EF7D1ED4D1B5AA60E6A3035293080BADF00DB16A");
    const QString person =
        QStringLiteral("https://khandaq.org/u#1.") + id + QStringLiteral(".0JjRgdCw.03F8C1");
    importing->cancel();
    PictureCameraKit::chooseCamera(qr);
    QVERIFY(film(pictureOf(person), [&opened] { return opened.count() > 0; }));
    QCOMPARE(opened.count(), 1);
    QCOMPARE(opened.first().first().toString(), person);
    QVERIFY(!importing->isPreviewing());
    QCOMPARE(camera.subscribers, 0);

    // A bare ID is no link of ours: said under the ways, and nothing opens.
    importing->cancel();
    PictureCameraKit::chooseCamera(qr);
    QVERIFY(film(pictureOf(id), [importing] { return !importing->refusalText().isEmpty(); }));
    QCOMPARE(importing->refusalText(), QStringLiteral("This is not a Khandaq link."));
    QCOMPARE(opened.count(), 1);
    QVERIFY(!importing->isPreviewing());
    QVERIFY(importing->linkField()->text().isEmpty());
}

void TestAirAppearanceExchange::cancelBackAndLeavingWriteNothing()
{
    const QByteArray before = settings->getAppearanceDocument();
    AirImportPage* importing = openImport();
    importing->previewLook(phoneLook());
    button(importing, "importCancel")->click();
    QTRY_VERIFY(!importing->isVisible());
    QVERIFY(!importing->isPreviewing());
    QCOMPARE(settings->getAppearanceDocument(), before);
    importing = openImport();
    importing->previewLook(phoneLook());
    button(importing, "importBack")->click();
    QTRY_VERIFY(!importing->isVisible());
    QCOMPARE(settings->getAppearanceDocument(), before);
    // Another section, and the page hidden.
    importing = openImport();
    importing->previewLook(phoneLook());
    page->showSection(AirSettingsPage::Section::Notifications);
    QVERIFY(!importing->isPreviewing());
    importing = openImport();
    importing->previewLook(phoneLook());
    page->hide();
    QVERIFY(!importing->isPreviewing());
    QCOMPARE(settings->getAppearanceDocument(), before);
    page->show();
}

void TestAirAppearanceExchange::theRouterGivesKindAToItsReaderNowOrLater()
{
    QTemporaryDir folder;
    QVERIFY(folder.isValid());
    Links::PendingLinkStore store(folder.filePath(QStringLiteral("pending-link.json")));
    bool ready = false;
    Links::Router router(store, [&ready] { return ready; }, [] { return qint64(1000); });
    QStringList taken;
    QStringList errors;
    router.setErrorHandler([&errors](const QString& message, const QString&) { errors.append(message); });
    router.setKindReader(&Exchange::isAppearanceLink, [&taken](const QString& text) { taken.append(text); });
    const QString link = Exchange::linkOf(phoneLook());
    // Before sign-in: kept, nothing shown.
    QVERIFY(router.open(link).what == Links::Decision::Do::StorePending);
    QVERIFY(taken.isEmpty());
    QVERIFY(!store.isEmpty());
    ready = true;
    QVERIFY(router.deliverPending());
    QCOMPARE(taken, QStringList{link});
    QVERIFY(errors.isEmpty());
    // Ready: at once, the scheme form too.
    router.open(QStringLiteral("khandaq://a/") + link.mid(link.indexOf(QLatin1Char('#')) + 1));
    QCOMPARE(taken.size(), 2);
    // A damaged one is the link's error; another unknown kind says update.
    router.open(link.left(link.size() - 6) + QStringLiteral("000000"));
    router.open(QStringLiteral("https://khandaq.org/x#1.ABC.1E297A"));
    QCOMPARE(taken.size(), 2);
    QCOMPARE(errors, (QStringList{QStringLiteral("damaged"), QStringLiteral("update")}));
    // Without a reader it is an error, as before stage 5.
    Links::Router plain(store, [] { return true; }, [] { return qint64(1000); });
    QStringList plainErrors;
    plain.setErrorHandler([&plainErrors](const QString& message, const QString&) { plainErrors.append(message); });
    plain.open(link);
    QCOMPARE(plainErrors, QStringList{QStringLiteral("update")});
}

void TestAirAppearanceExchange::nothingIsLoggedWithAPathANameOrALink()
{
    QTemporaryDir folder;
    QVERIFY(folder.isValid());
    const QString secret = QStringLiteral("secret-name-of-a-file");
    const QString damaged = writeFile(QDir(folder.path()), secret, QByteArray("{\"format\":"));
    const QString good = writeFile(QDir(folder.path()), secret + QStringLiteral("-2"), Exchange::fileBytes(phoneLook()));
    const QString link = Exchange::linkOf(phoneLook());
    heard.clear();
    const QtMessageHandler before = qInstallMessageHandler(listen);
    AirImportPage* const importing = openImport();
    for (const QString& path : {damaged, good}) {
        importing->pickFile = [&path](QWidget*, const QString&) { return path; };
        importing->chooseFile();
        waitFor(importing);
        importing->cancel();
    }
    importing->linkField()->setText(link);
    importing->importPasted();
    importing->cancel();
    importing->linkField()->setText(link.left(link.size() - 6) + QStringLiteral("000000"));
    importing->importPasted();
    AirExportPage* const exporting = openExport();
    const QString nowhere = folder.filePath(QStringLiteral("no/folder/") + secret);
    exporting->askPath = [&nowhere](QWidget*, const QString&, const QString&, const QString&) { return nowhere; };
    exporting->saveFile();
    qInstallMessageHandler(before);
    for (const QString& message : heard) {
        QVERIFY2(!message.contains(secret), qPrintable(message));
        QVERIFY2(!message.contains(folder.path()), qPrintable(message));
        QVERIFY2(!message.contains(QStringLiteral("khandaq.org/a")), qPrintable(message));
        QVERIFY2(!message.contains(link.mid(link.indexOf(QLatin1Char('#')) + 1, 20)), qPrintable(message));
        QVERIFY2(!message.contains(QStringLiteral("#d9")), qPrintable(message));
    }
    // The refusal was logged, by its code.
    QVERIFY(std::any_of(heard.cbegin(), heard.cend(),
                        [](const QString& message) { return message.contains(QStringLiteral("damaged")); }));
}

/**
 * Pictures for the eyes, only with KHANDAQ_EXCHANGE_SHOTS: Appearance with the two rows, Export with and without
 * Include my photo, the code, the line of a look too large for it, Import and its ways, the preview of a person's
 * colours with a warning and of a look whose photo did not travel, a refusal; in English, Arabic and Sindhi, light
 * and dark.
 */
void TestAirAppearanceExchange::exchangeShots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_EXCHANGE_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_EXCHANGE_SHOTS names no folder for the pictures");
    }
    QVERIFY(QDir().mkpath(folder));
    const QDir into(folder);
    // The text preview of Appearance as its own shots draw it.
    settings->setUseEmoticons(false);
    QTemporaryDir photos;
    QVERIFY(photos.isValid());
    page->resize(1100, 1000);
    const auto save = [&into](QWidget* widget, const QString& name) {
        QCoreApplication::processEvents();
        QTest::qWait(250);
        return widget->window()->grab().save(into.filePath(name));
    };
    const QJsonObject warned =
        parse(R"({"mode":"light","theme":"custom","black":false,"custom":{"base":"air","bubble-own":"#777777"},
                  "background":{"kind":"pattern","pattern":"zellij","intensity":0.5,"scale":1,"brightness":0},
                  "density":"regular","type":{"message":1.25,"weight":"heavier","spacing":"relaxed",
                  "families":{"latin":"plex","arabic":"naskh"}}})");
    QJsonObject keptPhoto = phoneLook();
    keptPhoto.insert(QStringLiteral("background"), parse(R"({"kind":"photo"})"));
    for (const char* const language : {"en", "ar", "sd"}) {
        Translator::translate(QLatin1String(language));
        page->setLayoutDirection(QLatin1String(language) == QLatin1String("en") ? Qt::LeftToRight : Qt::RightToLeft);
        for (const bool dark : {false, true}) {
            const QString tail = QStringLiteral("-%1-%2.png").arg(QLatin1String(language),
                                                                  dark ? QStringLiteral("dark") : QStringLiteral("light"));
            settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
            settings->setChatWallpaper(Wallpaper::Entry());
            openAppearance();
            QWidget* const appearance = page->findChild<QWidget*>(QStringLiteral("settingsPane_appearance"));
            auto* scroller = qobject_cast<QScrollArea*>(appearance);
            if (!scroller && appearance) {
                scroller = appearance->findChild<QScrollArea*>();
            }
            if (scroller) {
                scroller->ensureWidgetVisible(button(page.get(), "settingsImportAppearance"));
            }
            QVERIFY(save(page.get(), QStringLiteral("appearance-rows") + tail));
            AirExportPage* exporting = openExport();
            QVERIFY(save(page.get(), QStringLiteral("export") + tail));
            exporting->showCode();
            QVERIFY(save(page.get(), QStringLiteral("export-code") + tail));
            if (AirDialog* const dialog = page->window()->findChild<AirDialog*>(QStringLiteral("exportCodeDialog"))) {
                dialog->cancel();
            }
            QTest::qWait(300);
            button(exporting, "exportBack")->click();
            if (QLatin1String(language) == QLatin1String("en") || !dark) {
                const QString id = storePhoto(photos.filePath(QStringLiteral("wallpapers/") + aminaKey));
                QVERIFY(!id.isEmpty());
                exporting = openExport();
                exporting->setIncludePhoto(true);
                QVERIFY(save(page.get(), QStringLiteral("export-photo") + tail));
                button(exporting, "exportBack")->click();
            }
            AirImportPage* importing = openImport();
            importing->linkField()->setText(QStringLiteral("no link here"));
            importing->importPasted();
            QVERIFY(save(page.get(), QStringLiteral("import-ways") + tail));
            const QString refused = writeFile(QDir(photos.path()), QStringLiteral("refused"),
                                              QByteArray(R"({"format":"khandaq-appearance","version":2})"));
            importing->pickFile = [&refused](QWidget*, const QString&) { return refused; };
            importing->chooseFile();
            waitFor(importing);
            QVERIFY(save(page.get(), QStringLiteral("import-refused") + tail));
            importing->previewLook(warned);
            QVERIFY(save(page.get(), QStringLiteral("preview-warning") + tail));
            importing->previewLook(keptPhoto);
            QTest::qWait(400);
            QVERIFY(save(page.get(), QStringLiteral("preview-photo-kept") + tail));
            button(importing, "importBack")->click();
        }
    }
    // A look too large for a code.
    Translator::translate(QStringLiteral("en"));
    page->setLayoutDirection(Qt::LeftToRight);
    settings->setThemeMode(Settings::ThemeMode::Light);
    settings->applyAppearanceColours(coloursPerSide());
    Wallpaper::Entry dunes;
    dunes.kind = Wallpaper::Kind::Pattern;
    dunes.pattern = Wallpaper::Pattern::Dunes;
    settings->setChatWallpaper(dunes);
    AppearanceDocument::Text text;
    text.messageSize = 1.75;
    text.heavier = true;
    text.spacing = Air::TypeScale::Spacing::Compact;
    text.latin = QStringLiteral("system");
    text.arabic = QStringLiteral("system");
    settings->setMessageText(text);
    settings->setBlackBackground(true);
    openExport();
    QVERIFY(save(page.get(), QStringLiteral("export-too-large-en-light.png")));
    settings->setChatWallpaper(Wallpaper::Entry());
}

int main(int argc, char* argv[])
{
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        qputenv("CFFIXED_USER_HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    TestAirAppearanceExchange test(home.isValid() ? QDir::cleanPath(home.path()) : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "airappearanceexchange_test.moc"
