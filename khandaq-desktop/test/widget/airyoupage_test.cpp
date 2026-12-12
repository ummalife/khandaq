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

#include "src/widget/air/airyou.h"

#include "src/model/air/airstart.h"

#include "src/core/toxid.h"
#include "src/model/air/airconversation.h"
#include "src/model/air/airqr.h"
#include "src/model/links/links.h"
#include "src/model/names/namerules.h"
#include "src/model/profile/iprofileinfo.h"
#include "src/persistence/locklevel.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/spaces.h"
#include "src/widget/air/airnewcontact.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/form/setpassworddialog.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"
#include "src/widget/translator.h"

#include <QAction>
#include <QApplication>
#include <QClipboard>
#include <QDir>
#include <QFile>
#include <QFileDialog>
#include <QFileInfo>
#include <QLabel>
#include <QMenu>
#include <QPainter>
#include <QPointer>
#include <QScrollArea>
#include <QSignalSpy>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QTextEdit>
#include <QTimer>
#include <QtTest/QtTest>

#include <atomic>
#include <memory>

using AirStrings::Text;

namespace {
const QString key =
    QStringLiteral("DC43B11E32BDAFE763689CBFDC35F5A49DE19F8F68441D9FFFB8AEAE3A827951");

/** IProfileInfo without a Tox: it keeps what the page sets and says what it was asked. */
class FakeProfileInfo : public QObject, public IProfileInfo
{
    Q_OBJECT
public:
    bool setPassword(const QString& password_) override
    {
        password = password_;
        encrypted = passwordWorks;
        return passwordWorks;
    }
    bool deletePassword() override
    {
        ++passwordRemovals;
        encrypted = !passwordWorks;
        return passwordWorks;
    }
    bool isEncrypted() const override
    {
        return encrypted;
    }

    void copyId() const override
    {
        ++idCopies;
    }
    ToxId getSelfId() const override
    {
        // KHANDAQ (task 20): before the node made one there is no ID.
        if (noId) {
            return ToxId();
        }
        // The check of the ID goes with its antispam, as Tox makes it.
        return ToxId(key + antispam
                     + (antispam == QStringLiteral("12345678") ? QStringLiteral("077D")
                                                               : QStringLiteral("5908")));
    }
    void changeNospam() override
    {
        antispam = QStringLiteral("12345678");
        emit idChanged(getSelfId());
    }

    QString getUsername() const override
    {
        return username;
    }
    QString getStatusMessage() const override
    {
        return status;
    }
    // Tox takes a name or a status as it is, and says so, as Core does.
    void setUsername(const QString& name) override
    {
        ++nameSaves;
        if (refuseNames) {
            return;
        }
        username = name;
        emit usernameChanged(name);
    }
    void setStatusMessage(const QString& message) override
    {
        ++statusSaves;
        status = message;
        emit statusMessageChanged(message);
    }

    QString getProfileName() const override
    {
        return profileName;
    }
    QString getProfileFolder() const override
    {
        return folder;
    }
    RenameResult renameProfile(const QString& name) override
    {
        renamedTo = name;
        if (renameResult == RenameResult::OK) {
            profileName = name;
        }
        return renameResult;
    }
    SaveResult exportProfile(const QString& path) const override
    {
        exportedTo = path;
        return saveResult;
    }
    void removeProfile() override
    {
        ++removals;
    }
    void logout() override
    {
        ++logouts;
    }
    void logoutToImport(const QString& path) override
    {
        importedFrom = path;
        ++logouts;
    }

    void copyQr(const QImage& image) const override
    {
        copiedQr = image;
    }
    SaveResult saveQr(const QImage& image, const QString& path) const override
    {
        savedQr = image;
        exportedTo = path;
        return saveResult;
    }

    SetAvatarResult setAvatar(const QString& path) override
    {
        avatarPath = path;
        return avatarResult;
    }
    void removeAvatar() override
    {
        ++avatarRemovals;
    }

    SIGNAL_IMPL(FakeProfileInfo, idChanged, const ToxId& id)
    SIGNAL_IMPL(FakeProfileInfo, usernameChanged, const QString& name)
    SIGNAL_IMPL(FakeProfileInfo, statusMessageChanged, const QString& message)

    QString antispam = QStringLiteral("297A3343");
    QString username = QStringLiteral("Amina Rakhimova");
    QString status = QStringLiteral("Back after lunch");
    QString profileName = QStringLiteral("amina");
    QString folder = QStringLiteral("/profiles/");
    QString password;
    QString renamedTo;
    QString avatarPath;
    bool encrypted = true;
    bool noId = false;
    bool passwordWorks = true;
    bool refuseNames = false;
    RenameResult renameResult = RenameResult::OK;
    SaveResult saveResult = SaveResult::OK;
    SetAvatarResult avatarResult = SetAvatarResult::OK;
    int nameSaves = 0;
    int statusSaves = 0;
    int passwordRemovals = 0;
    int removals = 0;
    int logouts = 0;
    QString importedFrom;
    int avatarRemovals = 0;
    mutable int idCopies = 0;
    mutable QString exportedTo;
    mutable QImage copiedQr;
    mutable QImage savedQr;
};

template <typename T>
T* named(QWidget* page, const char* name)
{
    return page->findChild<T*>(QLatin1String(name));
}

/** The words of every toast over the window, the newest last. */
QStringList toasts(QWidget* page)
{
    QStringList words;
    for (const AirToast* const toast : page->window()->findChildren<AirToast*>()) {
        words.append(toast->text());
    }
    return words;
}

/** The dialog open over the window, if there is one. */
AirDialog* openDialog(QWidget* page)
{
    for (AirDialog* const dialog : page->window()->findChildren<AirDialog*>()) {
        if (dialog->isVisible()) {
            return dialog;
        }
    }
    return nullptr;
}

bool dialogSays(AirDialog* dialog, const QString& text)
{
    for (const QLabel* const label : dialog->findChildren<QLabel*>()) {
        if (label->isVisible() && label->text().contains(text)) {
            return true;
        }
    }
    return false;
}

void press(AirDialog* dialog, const char* button)
{
    dialog->findChild<AirButton*>(QLatin1String(button))->click();
}

/** KHANDAQ (links, task 11): your link as the page builds it, with your name. */
QString linkOf(const FakeProfileInfo& info)
{
    return Links::buildLink(QStringLiteral("u"), info.getSelfId().toString(), info.username);
}

/** Opens Share profile and takes one of its items, as a click on it does. */
bool share(QWidget* page, const char* item)
{
    auto* const button = page->findChild<QAbstractButton*>(QStringLiteral("youShare"));
    if (!button) {
        return false;
    }
    button->click();
    // An item that opens a dialog runs its loop, in which the menu can go.
    const QPointer<QMenu> menu = page->findChild<QMenu*>(QStringLiteral("youShareMenu"));
    if (!menu) {
        return false;
    }
    QAction* const action = menu->findChild<QAction*>(QLatin1String(item));
    if (!action) {
        return false;
    }
    action->trigger();
    if (menu) {
        menu->close();
    }
    // The menu goes with its close: the next one is found, not this one.
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
    return true;
}

/**
 * The name of the file the save dialog that item of Share profile opens suggests; the dialog is closed unanswered.
 */
QString suggestedFileName(QWidget* page, const char* item)
{
    QString name;
    QTimer poll;
    poll.setInterval(10);
    QObject::connect(&poll, &QTimer::timeout, [&name, &poll]() {
        auto* const dialog = qobject_cast<QFileDialog*>(QApplication::activeModalWidget());
        if (dialog) {
            name = QFileInfo(dialog->selectedFiles().value(0)).fileName();
            poll.stop();
            dialog->reject();
        }
    });
    poll.start();
    share(page, item);
    return name;
}

/**
 * KHANDAQ (task 20): opens More and takes one of its items, as a click on it does: QMenu hides itself
 * before it triggers the action, so the page has the focus back when the item runs.
 */
bool more(QWidget* page, const char* item)
{
    auto* const button = page->findChild<QAbstractButton*>(QStringLiteral("youMore"));
    if (!button) {
        return false;
    }
    button->click();
    QMenu* const menu = page->findChild<QMenu*>(QStringLiteral("youMoreMenu"));
    if (!menu) {
        return false;
    }
    QAction* const action = menu->findChild<QAction*>(QLatin1String(item));
    if (!action || !action->isEnabled()) {
        menu->close();
        QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
        return false;
    }
    menu->close();
    // A window system gives the window its activation back when the menu closes; the offscreen
    // platform of the tests does not, so the test does it.
    QApplication::setActiveWindow(page->window());
    action->trigger();
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
    return true;
}

/** Where a widget stands on the page. */
QRect placeOf(QWidget* page, QWidget* widget)
{
    return QRect(widget->mapTo(page, QPoint(0, 0)), widget->size());
}

/** The picture on the ground of the card, as the screen shows it, in gray for the decoder. */
QImage onGround(const QImage& picture)
{
    // At the ratio of the picture, so it is drawn pixel for pixel and not at its logical size.
    QImage ground(picture.size(), QImage::Format_ARGB32_Premultiplied);
    ground.setDevicePixelRatio(picture.devicePixelRatio());
    ground.fill(AirStyle::instance().color(AirTokens::Color::Surface));
    QPainter painter(&ground);
    painter.drawImage(QPoint(0, 0), picture);
    painter.end();
    return ground.convertToFormat(QImage::Format_Grayscale8);
}

/** What the quirc of the app reads in a gray picture. */
QStringList decoded(const QImage& gray)
{
    QStringList texts;
    for (const QByteArray& bytes : Air::qrDecode()(gray)) {
        texts.append(QString::fromUtf8(bytes));
    }
    return texts;
}

/** IMessageBoxManager that says nothing: the Settings of the theme tests never asks. */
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

/** The clipboard of the test's own platform only, never the one of the computer. */
bool clipboardIsOurs()
{
    return QGuiApplication::platformName() == QLatin1String("offscreen");
}

/** Types into a field as a person: all of it replaced by text, then Enter. */
void typeAndEnter(AirTextField* field, const QString& text)
{
    field->edit()->setFocus();
    field->edit()->selectAll();
    field->edit()->insertPlainText(text);
    QTest::keyClick(field->edit(), Qt::Key_Return);
}
} // namespace

class TestAirYouPage : public QObject
{
    Q_OBJECT
public:
    explicit TestAirYouPage(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void cleanupTestCase();
    void showsTheIdAndItsParts();
    void whoYouAreComesFirstAndTheCodeIsCompact();
    void theCardStandsBesideWhoYouAreWhenThereIsRoom();
    void theCodeOnThePageScans();
    void everyElementHasItsPlace();
    void theSecondSpaceKeepsNoPasswordFileOrLogOut();
    void copiesTheIdAndTheQrCode();
    void copiesTheLinkAndTheInvitation();
    void resetLinkAsksFirstInTheDangerColours();
    void beforeTheIdTheActionsWait();
    void moreDoesWhatItSays();
    void theCodeOpensFullScreen();
    void thePresenceSaysTheStateOfTheNode();
    void nameAndStatusAreEditedWhereTheyStand();
    void detailsOpenAndClose();
    void nameIsSavedWhenEditingEnds();
    void anEmptiedNameTakesTheNameBack();
    void aRefusedNameIsNotCalledSaved();
    void aNameTheRulesRefuseIsNotSaved();
    void aNameFromBeforeTheRulesIsOfferedCleaned();
    void escapeTakesTheEditBack();
    void fieldsKeepToTheBytesToxCarries();
    void theStatusMayBeEmpty();
    void passwordFollowsTheProfile();
    void thePasswordFieldSaysTheRuleItKeeps();
    void removingThePasswordAsksFirst();
    void thePasswordStaysWhileTheProfileOpensOnlyWithThePin();
    void renameSaysWhatHappened();
    void exportAndSaveSayWhatHappened();
    void aPhotoThatCannotBeReadIsSaid();
    void theFirstLaunchTileOffersAPhoto();
    void logoutSaysWhatItMeans();
    void deletingAsksWithTheProfileName();
    void noWordIsCutInAnyLanguage();
    void theWordsInFourLanguages();
    void wordsStandAtTheStartEdge();
    void screenshots();

private:
    const QString home;
    QuietMessages messages;
    Style style;
    /** The settings the pictures change the theme with; made by screenshots only. */
    std::unique_ptr<Settings> settings;
};

void TestAirYouPage::initTestCase()
{
    Q_INIT_RESOURCE(translations);
}

void TestAirYouPage::cleanupTestCase()
{
    Translator::translate(QStringLiteral("en"));
    settings.reset();
}

void TestAirYouPage::showsTheIdAndItsParts()
{
    FakeProfileInfo info;
    AirYouPage page(info);
    QCOMPARE(named<QLabel>(&page, "youKey")->text(), Air::keyLines(key));
    QCOMPARE(named<QLabel>(&page, "youAntispamPart")->text(), QStringLiteral("297A 3343"));
    QCOMPARE(named<QLabel>(&page, "youCheck")->text(), QStringLiteral("5908"));
    // KHANDAQ (links, task 11): the code holds your link, with your name, not "tox:" and the ID.
    const QString link = linkOf(info);
    QVERIFY(Links::parseLink(link).ok);
    QCOMPARE(Links::parseLink(link).toxId, info.getSelfId().toString());
    const Air::QrModules code = named<AirQrCard>(&page, "youQr")->code();
    QCOMPARE(code.side, Air::qrModules(link).side);
    QVERIFY(code.dark == Air::qrModules(link).dark);
    QVERIFY(code.side > 37);
    QCOMPARE(named<AirTextField>(&page, "youName")->text(), info.username);
    QCOMPARE(named<AirTextField>(&page, "youStatus")->text(), info.status);
    QCOMPARE(named<QLabel>(&page, "youFileName")->text(), QStringLiteral("amina.tox"));
}

/**
 * KHANDAQ (task 20, DESIGN-my-profile.md 2.1, test 1): who you are first, the tiles, then the code
 * at qr-compact: the photo at avatar-large over your name, the code under the tiles, all of it in
 * the first screen of a narrow window.
 */
void TestAirYouPage::whoYouAreComesFirstAndTheCodeIsCompact()
{
    FakeProfileInfo info;
    AirYouPage page(info);
    page.resize(560, 900);
    page.show();
    QCoreApplication::processEvents();
    QWidget* const photo = named<QWidget>(&page, "youPhoto");
    QWidget* const name = named<QWidget>(&page, "youName");
    QWidget* const qr = named<QWidget>(&page, "youQr");
    QWidget* const card = named<QWidget>(&page, "youQrCard");
    QWidget* const share = named<QWidget>(&page, "youShare");
    QVERIFY(photo && name && qr && share);
    QCOMPARE(qr->size(), QSize(AirTokens::Size::qrCompact, AirTokens::Size::qrCompact));
    QVERIFY(placeOf(&page, name).bottom() < placeOf(&page, qr).top());
    QCOMPARE(photo->size(), QSize(AirTokens::Size::avatarLarge, AirTokens::Size::avatarLarge));
    QVERIFY(placeOf(&page, photo).bottom() < placeOf(&page, name).top());
    QVERIFY(placeOf(&page, name).bottom() < placeOf(&page, share).top());
    QVERIFY(card);
    QVERIFY(placeOf(&page, share).bottom() < placeOf(&page, card).top());
    // The code takes a fifth of the height at most, and the whole card is in the first screen.
    QVERIFY(qr->height() * 5 <= page.height());
    QVERIFY(placeOf(&page, card).bottom() < page.height());
}

/**
 * KHANDAQ (task 20, DESIGN-my-profile.md 2.2): from 576 of room the card of the code stands upright
 * at the end of who you are, the tiles under both; under that, the order of the phones. Right to
 * left the card is at the left.
 */
void TestAirYouPage::theCardStandsBesideWhoYouAreWhenThereIsRoom()
{
    FakeProfileInfo info;
    AirYouPage page(info);
    page.resize(1100, 900);
    page.show();
    QCoreApplication::processEvents();
    QWidget* const photo = named<QWidget>(&page, "youPhoto");
    QWidget* const status = named<QWidget>(&page, "youStatusCard");
    QWidget* const card = named<QWidget>(&page, "youQrCard");
    QWidget* const share = named<QWidget>(&page, "youShare");
    QWidget* const reset = named<QWidget>(&page, "youResetLink");
    QVERIFY(photo && status && card && share && reset);
    QVERIFY(placeOf(&page, card).left() > placeOf(&page, photo).right());
    QVERIFY(placeOf(&page, card).top() < placeOf(&page, photo).bottom());
    // Upright: the code over its words.
    QVERIFY(placeOf(&page, named<QWidget>(&page, "youQr")).top() - placeOf(&page, card).top()
            <= AirTokens::Space::s16 + 1);
    // The hint right under the title, not at the far end of the card.
    QLabel* const title = named<AirYouQrButton>(&page, "youQrCard")->titleLabel();
    QLabel* const hint = named<AirYouQrButton>(&page, "youQrCard")->hintLabel();
    QVERIFY(placeOf(&page, hint).top() - placeOf(&page, title).bottom() <= AirTokens::Space::s8);
    const int above = std::max(placeOf(&page, card).bottom(), placeOf(&page, status).bottom());
    QVERIFY(placeOf(&page, share).top() > above);
    // The four tiles in one row, under both.
    QCOMPARE(placeOf(&page, reset).top(), placeOf(&page, share).top());
    QVERIFY(placeOf(&page, reset).right() >= placeOf(&page, card).left());

    // The edge of 576: the viewport of the page, not the page, is what has room.
    QScrollArea* const scroller = page.findChild<QScrollArea*>();
    const auto roomOf = [&page, scroller](int room) {
        for (int i = 0; i < 3; ++i) {
            page.resize(page.width() + room + 2 * AirTokens::Space::s32
                            - scroller->viewport()->width(),
                        900);
            QCoreApplication::processEvents();
        }
    };
    const int besideRoom = AirYouPage::besideRoom;
    QCOMPARE(besideRoom, 576);
    roomOf(besideRoom);
    QVERIFY(placeOf(&page, card).left() > placeOf(&page, photo).right());
    roomOf(besideRoom - 1);
    QVERIFY(placeOf(&page, card).top() > placeOf(&page, share).bottom());
    // Beside its words in the card: the words together in the middle of its height.
    QVERIFY(placeOf(&page, hint).top() - placeOf(&page, title).bottom() <= AirTokens::Space::s8);

    page.setLayoutDirection(Qt::RightToLeft);
    page.resize(1100, 900);
    QCoreApplication::processEvents();
    QVERIFY(placeOf(&page, card).right() < placeOf(&page, photo).left());
}

/**
 * KHANDAQ (task 20, DESIGN-my-profile.md 4.4): the code the page draws at qr-compact reads back as
 * your link, without a name and with the longest name hint, at device pixel ratios 1 and 2: each
 * module the same whole number of pixels and at least qr-module-min, four modules of white round it,
 * the version of level M.
 */
void TestAirYouPage::theCodeOnThePageScans()
{
    for (const QString& name : {QString(), QString(32, QChar(0x0414))}) {
        FakeProfileInfo info;
        info.username = name;
        AirYouPage page(info);
        page.resize(560, 900);
        page.show();
        QCoreApplication::processEvents();
        auto* const card = named<AirQrCard>(&page, "youQr");
        const QString link = linkOf(info);
        QCOMPARE(link.toUtf8().size(), name.isEmpty() ? 107 : 194);
        const int modules = card->code().side;
        QCOMPARE(modules, Air::qrModules(link).side);
        QCOMPARE(card->size(), QSize(AirTokens::Size::qrCompact, AirTokens::Size::qrCompact));
        QCOMPARE(decoded(onGround(card->grab().toImage())), QStringList{link});
        for (const qreal ratio : {1.0, 2.0}) {
            const QImage gray = onGround(card->picture(ratio));
            QCOMPARE(decoded(gray), QStringList{link});
            QRect dark;
            for (int y = 0; y < gray.height(); ++y) {
                const uchar* const line = gray.constScanLine(y);
                for (int x = 0; x < gray.width(); ++x) {
                    if (line[x] < 128) {
                        dark |= QRect(x, y, 1, 1);
                    }
                }
            }
            const QString where = QStringLiteral("%1 modules at %2").arg(modules).arg(ratio);
            QVERIFY2(dark.width() == dark.height(), qPrintable(where));
            QVERIFY2(dark.width() % modules == 0, qPrintable(where));
            const int pitch = dark.width() / modules;
            QVERIFY2(pitch >= qRound(AirTokens::Size::qrModuleMin * ratio), qPrintable(where));
            const int quiet = Air::qrQuietModules * pitch;
            QVERIFY2(dark.left() >= quiet && dark.top() >= quiet, qPrintable(where));
            QVERIFY2(gray.width() - 1 - dark.right() >= quiet, qPrintable(where));
            QVERIFY2(gray.height() - 1 - dark.bottom() >= quiet, qPrintable(where));
        }
    }
}

/**
 * KHANDAQ (task 20, DESIGN-my-profile.md 3, test 2): every element of the page before keeps a place,
 * Change antispam is gone into Reset link, and Share profile keeps the ways of the code itself.
 */
/**
 * KHANDAQ (task 18, D8; docs/DESIGN-spaces.md 3.1, 13.3): in the second space You keeps no password, file, Log out or
 * Delete: its password is random under its PIN, it has no file to name, it locks instead of logging out, and it is
 * deleted from Settings, Privacy, Lock. Its QR code is not offered under the path of its folder.
 */
void TestAirYouPage::theSecondSpaceKeepsNoPasswordFileOrLogOut()
{
    const char* const rows[] = {"youPassword", "youFileName", "youRename", "youExport", "youShowFolder", "youLogout",
                                "youDelete"};
    FakeProfileInfo info;
    {
        AirYouPage page(info);
        page.resize(1100, 900);
        page.show();
        for (const char* const name : rows) {
            QVERIFY2(!named<QWidget>(&page, name)->isHidden(), name);
        }
        QCOMPARE(suggestedFileName(&page, "youSaveQr"), QStringLiteral("amina.png"));
    }
    info.profileName = Spaces::profileName(Spaces::newId());
    AirYouPage page(info);
    page.resize(1100, 900);
    page.show();
    for (const char* const name : rows) {
        QVERIFY2(named<QWidget>(&page, name)->isHidden(), name);
    }
    QVERIFY(named<QWidget>(&page, "youPasswordRemove")->isHidden());
    QVERIFY(!more(&page, "youMoreLogout"));
    QVERIFY(info.logouts == 0);
    QCOMPARE(suggestedFileName(&page, "youSaveQr"), QStringLiteral("Khandaq.png"));
}

void TestAirYouPage::everyElementHasItsPlace()
{
    FakeProfileInfo info;
    AirYouPage page(info);
    page.resize(1100, 900);
    page.show();
    for (const char* const name :
         {"youPhoto", "youName", "youEditName", "youNameError", "youPresence", "youStatusCard",
          "youStatus", "youEditStatus", "youShare", "youCopyLink", "youCopyId", "youResetLink",
          "youQrCard", "youQr", "youMore", "youDetails", "youId", "youConnection", "youKey",
          "youAntispamPart", "youCheck", "youPassword", "youPasswordRemove", "youFileName",
          "youRename", "youExport", "youShowFolder", "youLogout", "youDelete"}) {
        QVERIFY2(named<QWidget>(&page, name), name);
    }
    QVERIFY(!named<QWidget>(&page, "youAntispam"));
    for (const char* const tile : {"youShare", "youCopyLink", "youCopyId", "youResetLink"}) {
        QVERIFY2(named<QAbstractButton>(&page, tile), tile);
    }
    if (QTest::currentTestFailed()) {
        return;
    }
    QCOMPARE(named<QAbstractButton>(&page, "youShare")->text(), AirStrings::text(Text::YouShare));
    QCOMPARE(named<QAbstractButton>(&page, "youResetLink")->text(),
             AirStrings::text(Text::YouResetLink));
    // Share profile: the invitation and the code itself; Reset link is a tile of its own.
    named<QAbstractButton>(&page, "youShare")->click();
    QMenu* const menu = page.findChild<QMenu*>(QStringLiteral("youShareMenu"));
    QVERIFY(menu);
    for (const char* const item : {"youCopyInvitation", "youCopyQr", "youSaveQr"}) {
        QVERIFY2(menu->findChild<QAction*>(QLatin1String(item)), item);
    }
    QVERIFY(!menu->findChild<QAction*>(QStringLiteral("youResetLink")));
    menu->close();
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
    QCOMPARE(named<QLabel>(&page, "youFileName")->text(), QStringLiteral("amina.tox"));
}

void TestAirYouPage::copiesTheIdAndTheQrCode()
{
    FakeProfileInfo info;
    AirYouPage page(info);
    page.resize(1100, 900);
    page.show();
    QVERIFY(named<QAbstractButton>(&page, "youCopyId"));
    named<QAbstractButton>(&page, "youCopyId")->click();
    QCOMPARE(info.idCopies, 1);
    QVERIFY(toasts(&page).contains(AirStrings::text(Text::YouIdCopied)));
    // KHANDAQ (links, task 11): Copy QR code is in Share profile, with the rest.
    QVERIFY(share(&page, "youCopyQr"));
    // Twelve pixels a module with the quiet zone: a picture that prints and scans well.
    const int side = named<AirQrCard>(&page, "youQr")->code().side + 8;
    QCOMPARE(info.copiedQr.size(), QSize(side * 12, side * 12));
    QVERIFY(toasts(&page).contains(AirStrings::text(Text::YouQrCopied)));
}

void TestAirYouPage::copiesTheLinkAndTheInvitation()
{
    if (!clipboardIsOurs()) {
        QSKIP("The clipboard here would be the computer's");
    }
    FakeProfileInfo info;
    AirYouPage page(info);
    page.resize(1100, 900);
    page.show();
    named<QAbstractButton>(&page, "youCopyLink")->click();
    QCOMPARE(QApplication::clipboard()->text(), linkOf(info));
    QVERIFY(toasts(&page).contains(AirStrings::text(Text::YouLinkCopied)));
    QVERIFY(share(&page, "youCopyInvitation"));
    QCOMPARE(QApplication::clipboard()->text(),
             AirStrings::text(Text::YouInvitationText).arg(linkOf(info)));
    QVERIFY(toasts(&page).contains(AirStrings::text(Text::YouInvitationCopied)));
    // Copy ID is still there and still copies the ID.
    named<QAbstractButton>(&page, "youCopyId")->click();
    QCOMPARE(info.idCopies, 1);
    // The link follows the name.
    info.setUsername(QStringLiteral("Amina"));
    named<QAbstractButton>(&page, "youCopyLink")->click();
    QCOMPARE(QApplication::clipboard()->text(), linkOf(info));
    QCOMPARE(Links::parseLink(QApplication::clipboard()->text()).nameHint, QStringLiteral("Amina"));
}

/**
 * KHANDAQ (task 20, F1, F2, F8, test 4): Reset link is a tile and the one change of the antispam:
 * its question names the links, the codes and the old ID, starts on Cancel as a question that
 * removes something does, and nothing changes before its verb.
 */
void TestAirYouPage::resetLinkAsksFirstInTheDangerColours()
{
    FakeProfileInfo info;
    AirYouPage page(info);
    page.resize(1100, 900);
    page.show();
    QApplication::setActiveWindow(&page);
    const QString before = linkOf(info);
    auto* const reset = named<QAbstractButton>(&page, "youResetLink");
    QVERIFY(reset);
    reset->click();
    AirDialog* const question = openDialog(&page);
    QVERIFY(question);
    QVERIFY(dialogSays(question, AirStrings::text(Text::YouResetLinkMessage)));
    QVERIFY(AirStrings::text(Text::YouResetLinkMessage).contains(QStringLiteral("old ID")));
    QCOMPARE(QApplication::focusWidget()->objectName(), QStringLiteral("dialogCancel"));
    press(question, "dialogCancel");
    QCOMPARE(info.antispam, QStringLiteral("297A3343"));
    QVERIFY(named<AirQrCard>(&page, "youQr")->code().dark == Air::qrModules(before).dark);

    reset->click();
    press(openDialog(&page), "dialogConfirm");
    QCOMPARE(info.antispam, QStringLiteral("12345678"));
    QVERIFY(toasts(&page).contains(AirStrings::text(Text::YouLinkReset)));
    // The code holds the new link; the old one names the old antispam; Details the new part.
    const QString after = linkOf(info);
    QVERIFY(after != before);
    QVERIFY(named<AirQrCard>(&page, "youQr")->code().dark == Air::qrModules(after).dark);
    QCOMPARE(Links::parseLink(after).nospam, QStringLiteral("12345678"));
    QCOMPARE(named<QLabel>(&page, "youAntispamPart")->text(), QStringLiteral("1234 5678"));
}

/**
 * KHANDAQ (task 20, F9, test 5): before your ID exists the four tiles and the card are off, the
 * card says so and Show QR code waits; they come on with the ID.
 */
void TestAirYouPage::beforeTheIdTheActionsWait()
{
    FakeProfileInfo info;
    info.noId = true;
    AirYouPage page(info);
    page.resize(1100, 900);
    page.show();
    QApplication::setActiveWindow(&page);
    for (const char* const tile : {"youShare", "youCopyLink", "youCopyId", "youResetLink"}) {
        QVERIFY2(named<QWidget>(&page, tile) && !named<QWidget>(&page, tile)->isEnabled(), tile);
    }
    auto* const card = named<QAbstractButton>(&page, "youQrCard");
    QVERIFY(card);
    QVERIFY(!card->isEnabled());
    const auto cardSays = [card](const QString& words) {
        for (const QLabel* const label : card->findChildren<QLabel*>()) {
            if (label->text() == words) {
                return true;
            }
        }
        return false;
    };
    QVERIFY(cardSays(AirStrings::text(Text::YouIdLoading)));
    QCOMPARE(named<AirQrCard>(&page, "youQr")->code().side, 0);
    named<QAbstractButton>(&page, "youCopyId")->click();
    card->click();
    QCOMPARE(info.idCopies, 0);
    QVERIFY(!openDialog(&page));
    QVERIFY(!more(&page, "youMoreShowQr"));

    info.noId = false;
    emit info.idChanged(info.getSelfId());
    for (const char* const tile : {"youShare", "youCopyLink", "youCopyId", "youResetLink"}) {
        QVERIFY2(named<QWidget>(&page, tile)->isEnabled(), tile);
    }
    QVERIFY(card->isEnabled());
    QVERIFY(cardSays(AirStrings::text(Text::YouQrScan)));
    QVERIFY(named<AirQrCard>(&page, "youQr")->code().side > 0);
}

/**
 * KHANDAQ (task 20, F3, test 6): More holds five items, and each does what the page does: the name
 * and the status take the caret, the photo menu opens, the code opens full screen, Log out asks.
 */
void TestAirYouPage::moreDoesWhatItSays()
{
    FakeProfileInfo info;
    AirYouPage page(info);
    page.resize(1100, 900);
    page.show();
    QApplication::setActiveWindow(&page);
    QVERIFY(named<QAbstractButton>(&page, "youMore"));
    named<QAbstractButton>(&page, "youMore")->click();
    QMenu* const menu = page.findChild<QMenu*>(QStringLiteral("youMoreMenu"));
    QVERIFY(menu);
    QStringList items;
    for (const QAction* const action : menu->actions()) {
        if (!action->isSeparator()) {
            items.append(action->objectName());
        }
    }
    QCOMPARE(items, (QStringList{QStringLiteral("youMoreEditName"), QStringLiteral("youMoreEditStatus"),
                                 QStringLiteral("youMoreChangePhoto"), QStringLiteral("youMoreShowQr"),
                                 QStringLiteral("youMoreLogout")}));
    menu->close();
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);

    QVERIFY(more(&page, "youMoreEditName"));
    QVERIFY(named<AirTextField>(&page, "youName")->edit()->hasFocus());
    QVERIFY(more(&page, "youMoreEditStatus"));
    QVERIFY(named<AirTextField>(&page, "youStatus")->edit()->hasFocus());
    QCOMPARE(info.nameSaves, 0);

    // The photo menu runs a loop of its own: a timer of the test sees it and closes it.
    QStringList photoItems;
    QTimer closer;
    closer.setInterval(50);
    QObject::connect(&closer, &QTimer::timeout, [&photoItems] {
        if (auto* const popup = qobject_cast<QMenu*>(QApplication::activePopupWidget())) {
            for (const QAction* const action : popup->actions()) {
                photoItems.append(action->text());
            }
            popup->close();
        }
    });
    closer.start();
    QVERIFY(more(&page, "youMoreChangePhoto"));
    QTRY_VERIFY(photoItems.contains(AirStrings::text(Text::YouPhotoChoose)));
    closer.stop();

    QVERIFY(more(&page, "youMoreShowQr"));
    AirDialog* const full = openDialog(&page);
    QVERIFY(full);
    QCOMPARE(full->objectName(), QStringLiteral("youQrDialog"));
    press(full, "dialogCancel");

    QVERIFY(more(&page, "youMoreLogout"));
    AirDialog* const question = openDialog(&page);
    QVERIFY(question);
    QVERIFY(dialogSays(question, AirStrings::text(Text::YouLogoutMessage)));
    press(question, "dialogCancel");
    QCOMPARE(info.logouts, 0);
}

/**
 * KHANDAQ (task 20, D2, test 7): a press on the card opens the code as large as the dialog holds,
 * whole pixels a module, with Copy QR code, Save QR code and Close; the desktop has no brightness to
 * raise (DESIGN-my-profile.md 4.3).
 */
void TestAirYouPage::theCodeOpensFullScreen()
{
    FakeProfileInfo info;
    AirYouPage page(info);
    page.resize(1100, 900);
    page.show();
    QApplication::setActiveWindow(&page);
    QVERIFY(named<QAbstractButton>(&page, "youQrCard"));
    named<QAbstractButton>(&page, "youQrCard")->click();
    AirDialog* const full = openDialog(&page);
    QVERIFY(full);
    auto* const code = full->findChild<AirQrCard*>(QStringLiteral("youQrFullCode"));
    QVERIFY(code);
    QVERIFY(code->code().dark == named<AirQrCard>(&page, "youQr")->code().dark);
    QVERIFY(code->width() > AirTokens::Size::qrCompact);
    QVERIFY(code->width() <= AirTokens::Size::qrMax);
    QCOMPARE(decoded(onGround(code->grab().toImage())), QStringList{linkOf(info)});
    QVERIFY(dialogSays(full, AirStrings::text(Text::YouQrTitle)));
    QVERIFY(dialogSays(full, info.username));
    QCOMPARE(full->findChild<AirButton*>(QStringLiteral("dialogChoice0"))->text(),
             AirStrings::text(Text::YouSaveQr));
    QCOMPARE(full->findChild<AirButton*>(QStringLiteral("dialogCancel"))->text(),
             AirStrings::text(Text::Close));
    press(full, "dialogConfirm");
    const int side = named<AirQrCard>(&page, "youQr")->code().side + 8;
    QCOMPARE(info.copiedQr.size(), QSize(side * 12, side * 12));
    QVERIFY(toasts(&page).contains(AirStrings::text(Text::YouQrCopied)));

    named<QAbstractButton>(&page, "youQrCard")->click();
    press(openDialog(&page), "dialogCancel");
    QTRY_VERIFY(!openDialog(&page));
}

/**
 * KHANDAQ (task 20, D6, F5): under your name the state of your node in short words (online,
 * connecting, offline), its dot on your photo in the colours of the "you" block; a press opens the
 * Network screen. How the node is linked stands in Details, in the words of the Link row.
 */
void TestAirYouPage::thePresenceSaysTheStateOfTheNode()
{
    FakeProfileInfo info;
    AirYouPage page(info);
    page.resize(1100, 900);
    page.show();
    auto* const pill = named<QAbstractButton>(&page, "youPresence");
    auto* const photo = named<QWidget>(&page, "youPhoto");
    QVERIFY(pill);
    // The middle of the dot at the bottom end corner of the photo.
    const int ring = AirTokens::Size::iconSmall + 2 * qRound(AirTokens::Stroke::focus);
    const QPoint dot(photo->width() - ring / 2, photo->height() - ring / 2);
    const auto dotColor = [photo, dot] {
        return QColor(photo->grab().toImage().pixel(dot * photo->devicePixelRatioF()));
    };
    const AirStyle& airStyle = AirStyle::instance();
    auto* const connection = named<QLabel>(&page, "youConnection");
    QVERIFY(connection);
    QCOMPARE(connection->accessibleName(), AirStrings::text(Text::YouConnection));
    struct Case
    {
        Air::NetworkState state;
        Text words;
        Text link;
        AirTokens::Color dot;
    };
    const Case cases[] = {
        {Air::NetworkState::Direct, Text::YouPresenceOnline, Text::NetworkLinkDirect,
         AirTokens::Color::Live},
        {Air::NetworkState::Relay, Text::YouPresenceOnline, Text::NetworkLinkRelay,
         AirTokens::Color::Live},
        {Air::NetworkState::Connecting, Text::NetworkTitleConnecting, Text::NetworkLinkNone,
         AirTokens::Color::Ink3},
        {Air::NetworkState::Restricted, Text::NetworkTitleConnecting, Text::NetworkLinkNone,
         AirTokens::Color::Ink3},
        {Air::NetworkState::Offline, Text::YouPresenceOffline, Text::NetworkLinkNone,
         AirTokens::Color::Danger},
    };
    for (const Case& c : cases) {
        page.setNetwork(c.state);
        QCOMPARE(pill->text(), AirStrings::text(c.words));
        QCOMPARE(pill->accessibleName(), pill->text());
        QCOMPARE(connection->text(), AirStrings::text(c.link));
        QCOMPARE(dotColor(), airStyle.color(c.dot));
    }
    // The pill no longer says how the node is linked.
    QVERIFY(AirStrings::presenceText(Air::NetworkState::Direct)
            != AirStrings::networkTitle(Air::NetworkState::Direct));
    QCOMPARE(AirStrings::text(Text::YouPresenceOnline), QStringLiteral("Online"));
    QCOMPARE(AirStrings::text(Text::NetworkTitleConnecting), QStringLiteral("Connecting"));
    QCOMPARE(AirStrings::text(Text::YouPresenceOffline), QStringLiteral("Offline"));
    // Connection reads in the direction of the interface; the parts of the ID still from the left.
    page.setLayoutDirection(Qt::RightToLeft);
    QCOMPARE(connection->layoutDirection(), Qt::RightToLeft);
    QCOMPARE(named<QLabel>(&page, "youKey")->layoutDirection(), Qt::LeftToRight);
    page.setLayoutDirection(Qt::LeftToRight);

    QSignalSpy opened(&page, &AirYouPage::networkRequested);
    pill->click();
    QCOMPARE(opened.count(), 1);

    // A state that comes before the page is shown: the pill takes the width of its new words, none
    // of them cut, in both directions.
    for (const Qt::LayoutDirection direction : {Qt::LeftToRight, Qt::RightToLeft}) {
        FakeProfileInfo early;
        AirYouPage later(early);
        later.setLayoutDirection(direction);
        later.setNetwork(Air::NetworkState::Direct);
        later.resize(560, 900);
        later.show();
        QCoreApplication::processEvents();
        auto* const shown = named<AirPresencePill>(&later, "youPresence");
        QCOMPARE(shown->text(), AirStrings::presenceText(Air::NetworkState::Direct));
        QVERIFY2(shown->width() >= shown->sizeHint().width(),
                 qPrintable(QStringLiteral("%1 < %2").arg(shown->width()).arg(shown->sizeHint().width())));
        QCOMPARE(shown->shownText(), shown->text());
    }
}

/**
 * KHANDAQ (task 20, DESIGN-my-profile.md 3, Editing): the edit glyphs and a press on the status card
 * put the caret in the field, all of it chosen; what is saved and when stays as before.
 */
void TestAirYouPage::nameAndStatusAreEditedWhereTheyStand()
{
    FakeProfileInfo info;
    AirYouPage page(info);
    page.resize(1100, 900);
    page.show();
    QApplication::setActiveWindow(&page);
    auto* const name = named<AirTextField>(&page, "youName");
    auto* const status = named<AirTextField>(&page, "youStatus");
    QVERIFY(named<QAbstractButton>(&page, "youEditName") && named<QAbstractButton>(&page, "youEditStatus"));
    QVERIFY(named<QWidget>(&page, "youStatusCard"));
    named<QAbstractButton>(&page, "youEditName")->click();
    QVERIFY(name->edit()->hasFocus());
    QCOMPARE(name->edit()->textCursor().selectedText(), info.username);
    named<QAbstractButton>(&page, "youEditStatus")->click();
    QVERIFY(status->edit()->hasFocus());
    QCOMPARE(status->edit()->textCursor().selectedText(), info.status);
    // The card around the status takes a press for its field.
    name->edit()->setFocus();
    QTest::mouseClick(named<QWidget>(&page, "youStatusCard"), Qt::LeftButton, Qt::NoModifier,
                      QPoint(AirTokens::Space::s4, AirTokens::Space::s4));
    QVERIFY(status->edit()->hasFocus());
    QCOMPARE(info.nameSaves, 0);
    QCOMPARE(info.statusSaves, 0);
    // The name stands in the middle, as wide as it is.
    QVERIFY(name->width() < page.width() / 2);
}

/** KHANDAQ (task 20): Details are closed at first; opened, they show the three parts of the ID. */
void TestAirYouPage::detailsOpenAndClose()
{
    FakeProfileInfo info;
    AirYouPage page(info);
    page.resize(1100, 900);
    page.show();
    auto* const details = named<QAbstractButton>(&page, "youDetails");
    QVERIFY(details);
    QCOMPARE(details->text(), AirStrings::text(Text::YouDetails));
    QVERIFY(!named<QWidget>(&page, "youId")->isVisible());
    details->click();
    QVERIFY(named<QWidget>(&page, "youId")->isVisible());
    QCOMPARE(named<QLabel>(&page, "youCheck")->text(), QStringLiteral("5908"));
    details->click();
    QVERIFY(!named<QWidget>(&page, "youId")->isVisible());
}

void TestAirYouPage::nameIsSavedWhenEditingEnds()
{
    FakeProfileInfo info;
    AirYouPage page(info);
    page.resize(1100, 900);
    page.show();
    QApplication::setActiveWindow(&page);
    auto* const name = named<AirTextField>(&page, "youName");
    typeAndEnter(name, QStringLiteral("  Amina Rahim  "));
    QCOMPARE(info.username, QStringLiteral("Amina Rahim"));
    QCOMPARE(name->text(), QStringLiteral("Amina Rahim"));
    QVERIFY(toasts(&page).contains(AirStrings::text(Text::YouSaved)));

    // Leaving the field saves what it holds, as Enter does.
    name->edit()->setFocus();
    name->edit()->selectAll();
    name->edit()->insertPlainText(QStringLiteral("Amina"));
    named<AirTextField>(&page, "youStatus")->edit()->setFocus();
    QCOMPARE(info.username, QStringLiteral("Amina"));
    QCOMPARE(info.nameSaves, 2);
}

void TestAirYouPage::anEmptiedNameTakesTheNameBack()
{
    FakeProfileInfo info;
    AirYouPage page(info);
    page.show();
    QApplication::setActiveWindow(&page);
    auto* const name = named<AirTextField>(&page, "youName");
    typeAndEnter(name, QStringLiteral("   "));
    QCOMPARE(info.nameSaves, 0);
    QCOMPARE(name->text(), QStringLiteral("Amina Rakhimova"));
    // The same name again is nothing new either.
    typeAndEnter(name, QStringLiteral("Amina Rakhimova"));
    QCOMPARE(info.nameSaves, 0);
    QVERIFY(!toasts(&page).contains(AirStrings::text(Text::YouSaved)));
}

void TestAirYouPage::aRefusedNameIsNotCalledSaved()
{
    FakeProfileInfo info;
    info.refuseNames = true;
    AirYouPage page(info);
    page.show();
    QApplication::setActiveWindow(&page);
    auto* const name = named<AirTextField>(&page, "youName");
    typeAndEnter(name, QStringLiteral("Amina"));
    QCOMPARE(info.nameSaves, 1);
    // The field shows the name Tox kept.
    QCOMPARE(name->text(), QStringLiteral("Amina Rakhimova"));
    QVERIFY(!toasts(&page).contains(AirStrings::text(Text::YouSaved)));
}

/**
 * KHANDAQ (names, 30.11.2026, NAMES.md §3.3): a name the rules refuse is not saved, by Enter or by
 * leaving the field: the field keeps what was typed, the error stands under it a moment after the
 * typing stops, and goes as soon as the name passes.
 */
void TestAirYouPage::aNameTheRulesRefuseIsNotSaved()
{
    FakeProfileInfo info;
    AirYouPage page(info);
    page.resize(1100, 900);
    page.show();
    QApplication::setActiveWindow(&page);
    auto* const name = named<AirTextField>(&page, "youName");
    auto* const error = named<QLabel>(&page, "youNameError");
    QVERIFY(error);
    QVERIFY(!error->isVisible());

    const QString wrong = QStringLiteral("Amina-2");
    name->edit()->setFocus();
    name->edit()->selectAll();
    name->edit()->insertPlainText(wrong);
    // Not at every letter: a moment after the typing stops.
    QVERIFY(!error->isVisible());
    QTRY_VERIFY(error->isVisible());
    QCOMPARE(error->text(), Names::errorText(Names::validateOwnName(wrong)));
    QCOMPARE(error->textFormat(), Qt::PlainText);

    QTest::keyClick(name->edit(), Qt::Key_Return);
    named<AirTextField>(&page, "youStatus")->edit()->setFocus();
    QCOMPARE(info.nameSaves, 0);
    QCOMPARE(info.username, QStringLiteral("Amina Rakhimova"));
    QCOMPARE(name->text(), wrong);
    QVERIFY(error->isVisible());
    QVERIFY(!toasts(&page).contains(AirStrings::text(Text::YouSaved)));

    // Mended, the error goes at once, and the name is saved as the rules give it.
    name->edit()->setFocus();
    name->edit()->selectAll();
    name->edit()->insertPlainText(QStringLiteral("Amina "));
    QVERIFY(!error->isVisible());
    QTest::keyClick(name->edit(), Qt::Key_Return);
    QCOMPARE(info.nameSaves, 1);
    QCOMPARE(info.username, QStringLiteral("Amina"));
}

/**
 * KHANDAQ (names, 30.11.2026, NAMES.md §3.5): a name kept from before the rules shows as it is,
 * with its error under it, and is not changed: Fix of the name band puts it in the field as the
 * rules clean it, with the error of the old name, and saves nothing until Enter.
 */
void TestAirYouPage::aNameFromBeforeTheRulesIsOfferedCleaned()
{
    FakeProfileInfo info;
    const QString old = QStringLiteral("Amina 2") + QChar(0x202E);
    info.username = old;
    AirYouPage page(info);
    page.resize(1100, 900);
    page.show();
    QApplication::setActiveWindow(&page);
    auto* const name = named<AirTextField>(&page, "youName");
    auto* const error = named<QLabel>(&page, "youNameError");
    const QString oldError = Names::errorText(Names::validateOwnName(old));
    QCOMPARE(name->text(), old);
    QVERIFY(error->isVisible());
    QCOMPARE(error->text(), oldError);
    // Leaving the field as it is changes nothing.
    name->edit()->setFocus();
    named<AirTextField>(&page, "youStatus")->edit()->setFocus();
    QCOMPARE(info.nameSaves, 0);

    page.offerNameFix();
    QCOMPARE(name->text(), QStringLiteral("Amina 2"));
    QVERIFY(name->edit()->hasFocus());
    QCOMPARE(error->text(), oldError);
    // Leaving the offer saves nothing: only Enter does.
    named<AirTextField>(&page, "youStatus")->edit()->setFocus();
    QCOMPARE(info.nameSaves, 0);
    QCOMPARE(info.username, old);
    QCOMPARE(name->text(), QStringLiteral("Amina 2"));
    name->edit()->setFocus();
    QTest::keyClick(name->edit(), Qt::Key_Return);
    QCOMPARE(info.nameSaves, 1);
    QCOMPARE(info.username, QStringLiteral("Amina 2"));
    QVERIFY(!error->isVisible());

    // A name with nothing left of it offers the empty field and the error of an empty name.
    info.username = QStringLiteral("2024");
    page.offerNameFix();
    QCOMPARE(name->text(), QString());
    QCOMPARE(error->text(), Names::errorText(Names::validateOwnName(QString())));

    // KHANDAQ (names, 01.12.2026): a name only contract v1 refused, for its digits or its hyphen, is
    // an ordinary name now: no error under it, though the rules would write its apostrophe otherwise.
    for (const QString& plain : {QStringLiteral("Amina 2"), QStringLiteral("Amina-Zahra"),
                                 QStringLiteral("O") + QChar(0x2019) + QStringLiteral("Brien")}) {
        FakeProfileInfo mended;
        mended.username = plain;
        AirYouPage mendedPage(mended);
        mendedPage.resize(1100, 900);
        mendedPage.show();
        QCOMPARE(named<AirTextField>(&mendedPage, "youName")->text(), plain);
        QVERIFY(!named<QLabel>(&mendedPage, "youNameError")->isVisible());
        QCOMPARE(mended.nameSaves, 0);
    }
}

void TestAirYouPage::escapeTakesTheEditBack()
{
    FakeProfileInfo info;
    AirYouPage page(info);
    page.show();
    QApplication::setActiveWindow(&page);
    auto* const status = named<AirTextField>(&page, "youStatus");
    status->edit()->setFocus();
    status->edit()->selectAll();
    status->edit()->insertPlainText(QStringLiteral("Away"));
    QTest::keyClick(status->edit(), Qt::Key_Escape);
    QCOMPARE(status->text(), QStringLiteral("Back after lunch"));
    QCOMPARE(info.statusSaves, 0);
}

void TestAirYouPage::fieldsKeepToTheBytesToxCarries()
{
    FakeProfileInfo info;
    AirYouPage page(info);
    page.show();
    auto* const name = named<AirTextField>(&page, "youName");
    name->edit()->setFocus();
    name->edit()->selectAll();
    name->edit()->insertPlainText(QString(200, QLatin1Char('a')));
    QCOMPARE(name->text().toUtf8().size(), Air::nameLimitBytes);
    // Two bytes a letter: 504 Cyrillic letters fill the 1007 bytes of a status but one.
    auto* const status = named<AirTextField>(&page, "youStatus");
    status->edit()->setFocus();
    status->edit()->selectAll();
    status->edit()->insertPlainText(QString(600, QChar(0x0414)));
    QCOMPARE(status->text().size(), 503);
    QVERIFY(status->text().toUtf8().size() <= Air::statusLimitBytes);
}

void TestAirYouPage::theStatusMayBeEmpty()
{
    FakeProfileInfo info;
    AirYouPage page(info);
    page.show();
    QApplication::setActiveWindow(&page);
    auto* const status = named<AirTextField>(&page, "youStatus");
    status->edit()->setFocus();
    status->edit()->selectAll();
    status->edit()->textCursor().removeSelectedText();
    QTest::keyClick(status->edit(), Qt::Key_Return);
    QCOMPARE(info.statusSaves, 1);
    QCOMPARE(info.status, QString());
}

void TestAirYouPage::passwordFollowsTheProfile()
{
    FakeProfileInfo info;
    info.encrypted = false;
    AirYouPage page(info);
    page.resize(1100, 900);
    page.show();
    auto* const button = named<AirButton>(&page, "youPassword");
    auto* const remove = named<AirButton>(&page, "youPasswordRemove");
    QCOMPARE(button->text(), AirStrings::text(Text::YouPasswordSet));
    QVERIFY(remove->isHidden());

    page.applyNewPassword(QStringLiteral("correct horse"));
    QCOMPARE(info.password, QStringLiteral("correct horse"));
    QCOMPARE(button->text(), AirStrings::text(Text::YouPasswordChange));
    QVERIFY(!remove->isHidden());
    QVERIFY(toasts(&page).contains(AirStrings::text(Text::YouPasswordChanged)));

    // When the history cannot take it, a dialog names what failed.
    info.passwordWorks = false;
    page.applyNewPassword(QStringLiteral("battery staple"));
    AirDialog* const notice = openDialog(&page);
    QVERIFY(notice);
    QVERIFY(dialogSays(notice, AirStrings::text(Text::YouPasswordFailedTitle)));
}

void TestAirYouPage::thePasswordStaysWhileTheProfileOpensOnlyWithThePin()
{
    // KHANDAQ (task 18, D6): at level 2 the password is sealed under the lock as it is.
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    FakeProfileInfo info;
    info.folder = dir.path();
    AirYouPage page(info);
    page.resize(1100, 900);
    page.show();
    auto* const button = named<AirButton>(&page, "youPassword");
    auto* const remove = named<AirButton>(&page, "youPasswordRemove");
    auto* const text = named<QLabel>(&page, "youPasswordText");
    QVERIFY(button->isEnabled());
    QCOMPARE(text->text(), AirStrings::text(Text::YouPasswordOn));
    QVERIFY(LockLevel::write(dir.path(), info.profileName, LockVault::SecretKey::fromBytes(QByteArray(32, 'k')),
                             QStringLiteral("correct horse")));
    page.refresh();
    QVERIFY(!button->isEnabled());
    QVERIFY(!remove->isEnabled());
    QCOMPARE(text->text(), AirStrings::text(Text::LockLevelTwoNoChange));
    QVERIFY(LockLevel::remove(dir.path(), info.profileName));
    page.refresh();
    QVERIFY(button->isEnabled());
    QVERIFY(remove->isEnabled());
}

void TestAirYouPage::thePasswordFieldSaysTheRuleItKeeps()
{
    // KHANDAQ (follow-ups 09.12): a screen reader hears the length the dialog of a new password keeps,
    // Air::newPasswordMinLength as the start window has it (E19); the field said 6, the rule of qTox.
    SetPasswordDialog dialog(QStringLiteral("A new password"), QString());
    auto* const field = dialog.findChild<QWidget*>(QStringLiteral("passwordlineEdit"));
    QVERIFY(field);
    const QString said = field->accessibleDescription();
    QVERIFY2(said.contains(QString::number(Air::newPasswordMinLength)), qPrintable(said));
    QVERIFY2(!said.contains(QLatin1Char('6')), qPrintable(said));
    QCOMPARE(Air::newPasswordProblem(QStringLiteral("abcd123"), QString()), Air::NewPasswordProblem::Short);
    QCOMPARE(Air::newPasswordProblem(QStringLiteral("abcd1234"), QString()),
             Air::NewPasswordProblem::RepeatFirst);
}

void TestAirYouPage::removingThePasswordAsksFirst()
{
    FakeProfileInfo info;
    AirYouPage page(info);
    page.resize(1100, 900);
    page.show();
    QApplication::setActiveWindow(&page);
    named<AirButton>(&page, "youPasswordRemove")->click();
    AirDialog* const question = openDialog(&page);
    QVERIFY(question);
    QVERIFY(dialogSays(question, AirStrings::text(Text::YouPasswordRemoveMessage)));
    // A question that removes something starts on Cancel.
    QCOMPARE(QApplication::focusWidget()->objectName(), QStringLiteral("dialogCancel"));
    press(question, "dialogConfirm");
    QCOMPARE(info.passwordRemovals, 1);
    QVERIFY(named<AirButton>(&page, "youPasswordRemove")->isHidden());
    QVERIFY(toasts(&page).contains(AirStrings::text(Text::YouPasswordRemoved)));
}

void TestAirYouPage::renameSaysWhatHappened()
{
    FakeProfileInfo info;
    AirYouPage page(info);
    page.resize(1100, 900);
    page.show();
    page.applyRename(QStringLiteral("  amina  "));
    QVERIFY(info.renamedTo.isEmpty());

    page.applyRename(QStringLiteral(" amina-work "));
    QCOMPARE(info.renamedTo, QStringLiteral("amina-work"));
    QCOMPARE(named<QLabel>(&page, "youFileName")->text(), QStringLiteral("amina-work.tox"));
    QVERIFY(toasts(&page).contains(AirStrings::text(Text::YouRenamed)));

    info.renameResult = IProfileInfo::RenameResult::ProfileAlreadyExists;
    page.applyRename(QStringLiteral("home"));
    AirDialog* const exists = openDialog(&page);
    QVERIFY(exists);
    QVERIFY(dialogSays(exists, AirStrings::text(Text::YouRenameExists).arg(QStringLiteral("home"))));
    press(exists, "dialogConfirm");

    info.renameResult = IProfileInfo::RenameResult::Error;
    page.applyRename(QStringLiteral("home"));
    QVERIFY(dialogSays(openDialog(&page), AirStrings::text(Text::YouRenameError)));
}

void TestAirYouPage::exportAndSaveSayWhatHappened()
{
    FakeProfileInfo info;
    AirYouPage page(info);
    page.resize(1100, 900);
    page.show();
    page.applyExport(QStringLiteral("/copies/amina.tox"));
    QCOMPARE(info.exportedTo, QStringLiteral("/copies/amina.tox"));
    QVERIFY(toasts(&page).contains(AirStrings::text(Text::YouExported)));
    page.applySaveQr(QStringLiteral("/copies/amina.png"));
    // KHANDAQ (links, task 11): the code of your link, twelve pixels a module with the quiet zone.
    const int side = named<AirQrCard>(&page, "youQr")->code().side + 8;
    QCOMPARE(info.savedQr.size(), QSize(side * 12, side * 12));
    QVERIFY(toasts(&page).contains(AirStrings::text(Text::YouQrSaved)));

    info.saveResult = IProfileInfo::SaveResult::NoWritePermission;
    page.applyExport(QStringLiteral("/read-only/amina.tox"));
    AirDialog* const notice = openDialog(&page);
    QVERIFY(notice);
    QVERIFY(dialogSays(notice, AirStrings::text(Text::YouExportFailedTitle)));
    QVERIFY(dialogSays(notice, AirStrings::text(Text::YouNotWritable)));
}

void TestAirYouPage::aPhotoThatCannotBeReadIsSaid()
{
    FakeProfileInfo info;
    AirYouPage page(info);
    page.resize(1100, 900);
    page.show();
    page.applyPhoto(QStringLiteral("/photos/me.jpg"));
    QCOMPARE(info.avatarPath, QStringLiteral("/photos/me.jpg"));
    QVERIFY(!openDialog(&page));

    info.avatarResult = IProfileInfo::SetAvatarResult::CanNotRead;
    page.applyPhoto(QStringLiteral("/photos/notes.txt"));
    AirDialog* const unreadable = openDialog(&page);
    QVERIFY(unreadable);
    QVERIFY(dialogSays(unreadable, AirStrings::text(Text::YouPhotoUnreadable)));
    press(unreadable, "dialogConfirm");

    info.avatarResult = IProfileInfo::SetAvatarResult::TooLarge;
    page.applyPhoto(QStringLiteral("/photos/huge.png"));
    QVERIFY(dialogSays(openDialog(&page), AirStrings::text(Text::YouPhotoTooLarge)));
}

/**
 * @brief KHANDAQ (beta ideas 2026-11-20): at first launch the tile offers a photo on the sunken
 * ground where You shows the initials on ink; a photo chosen fills it in both.
 */
void TestAirYouPage::theFirstLaunchTileOffersAPhoto()
{
    AirYouPhoto tile;
    tile.resize(tile.sizeHint());
    tile.setPerson(QStringLiteral("Amina Yusuf"), QPixmap());
    // Inside the tile, clear of its edge, its corners and what stands in its middle.
    const QPoint ground(8, tile.height() / 2);
    const auto colorAt = [&tile, &ground] {
        return QColor(tile.grab().toImage().pixel(ground * tile.devicePixelRatioF()));
    };
    QCOMPARE(colorAt(), AirStyle::instance().color(AirTokens::Color::Ink));

    tile.setOffersPhoto(true);
    QVERIFY(!tile.hasPhoto());
    QCOMPARE(colorAt(), AirStyle::instance().color(AirTokens::Color::Sunken));

    QPixmap photo(256, 256);
    photo.fill(QColor(200, 40, 40));
    tile.setPerson(QString(), photo);
    QVERIFY(tile.hasPhoto());
    QCOMPARE(colorAt(), QColor(200, 40, 40));
}

void TestAirYouPage::logoutSaysWhatItMeans()
{
    FakeProfileInfo info;
    info.encrypted = false;
    AirYouPage page(info);
    page.resize(1100, 900);
    page.show();
    QApplication::setActiveWindow(&page);
    // Without a password, the note under the button says who can get back in.
    const QString open = AirStrings::text(Text::YouLogoutMessageNoPassword);
    bool said = false;
    for (const QLabel* const label : page.findChildren<QLabel*>()) {
        said = said || label->text() == open;
    }
    QVERIFY(said);

    page.askLogout();
    AirDialog* const question = openDialog(&page);
    QVERIFY(question);
    QVERIFY(dialogSays(question, open));
    press(question, "dialogCancel");
    QCOMPARE(info.logouts, 0);

    named<AirButton>(&page, "youLogout")->click();
    press(openDialog(&page), "dialogConfirm");
    QCOMPARE(info.logouts, 1);
}

void TestAirYouPage::deletingAsksWithTheProfileName()
{
    FakeProfileInfo info;
    AirYouPage page(info);
    page.resize(1100, 900);
    page.show();
    QApplication::setActiveWindow(&page);
    named<AirButton>(&page, "youDelete")->click();
    AirDialog* const question = openDialog(&page);
    QVERIFY(question);
    QVERIFY(dialogSays(question, AirStrings::text(Text::YouDeleteMessage).arg(QStringLiteral("amina"))));
    QCOMPARE(QApplication::focusWidget()->objectName(), QStringLiteral("dialogCancel"));
    press(question, "dialogCancel");
    QCOMPARE(info.removals, 0);

    named<AirButton>(&page, "youDelete")->click();
    press(openDialog(&page), "dialogConfirm");
    QCOMPARE(info.removals, 1);
}

/**
 * KHANDAQ (task 20, test 8): in English, Russian, Arabic and Chinese, wide and narrow, no word of a
 * tile is cut and none runs out of its tile, the state is not cut short, and the words of the card
 * fit where they stand.
 */
void TestAirYouPage::noWordIsCutInAnyLanguage()
{
    for (const QString& language :
         {QStringLiteral("en"), QStringLiteral("ru"), QStringLiteral("ar"), QStringLiteral("zh_CN")}) {
        Translator::translate(language);
        FakeProfileInfo info;
        AirYouPage page(info);
        page.setNetwork(Air::NetworkState::Restricted);
        page.show();
        for (const int width : {1100, 640, 420, 360}) {
            page.resize(width, 900);
            QCoreApplication::processEvents();
            const QString where = language + QStringLiteral(" %1").arg(width);
            for (AirYouTile* const tile : page.findChildren<AirYouTile*>()) {
                QVERIFY2(tile->isWide() || tile->fitsUpright(tile->width()),
                         qPrintable(where + tile->objectName()));
                QVERIFY2(tile->height() >= tile->heightForWidth(tile->width()),
                         qPrintable(where + tile->objectName()));
            }
            auto* const pill = named<QWidget>(&page, "youPresence");
            QVERIFY2(pill->width() >= pill->sizeHint().width(), qPrintable(where));
            auto* const card = named<AirYouQrButton>(&page, "youQrCard");
            QVERIFY2(card->shape() != AirYouQrButton::Shape::Beside
                         || card->wordsFitBeside(card->width()),
                     qPrintable(where));
            QVERIFY2(placeOf(&page, card).right() < page.width(), qPrintable(where));
        }
    }
    Translator::translate(QStringLiteral("en"));
    QCOMPARE(QGuiApplication::layoutDirection(), Qt::LeftToRight);
}

/** KHANDAQ (task 20, DESIGN-my-profile.md 6): the new words in Russian, Arabic and Chinese. */
void TestAirYouPage::theWordsInFourLanguages()
{
    struct Words
    {
        QString language;
        QStringList words;
    };
    const QVector<Text> texts{Text::YouPageTitle, Text::YouQrTitle, Text::YouQrScan,
                              Text::YouShare, Text::YouResetLinkMessage};
    const QVector<Words> all{
        {QStringLiteral("en"),
         {QStringLiteral("My profile"), QStringLiteral("My QR code"), QStringLiteral("Scan to add me"),
          QStringLiteral("Share profile"),
          QStringLiteral("Old links, QR codes and your old ID will stop taking new requests. Your "
                         "contacts stay.")}},
        {QStringLiteral("ru"),
         {QStringLiteral("Мой профиль"), QStringLiteral("Мой QR-код"),
          QStringLiteral("Отсканируйте, чтобы добавить меня"), QStringLiteral("Поделиться профилем"),
          QStringLiteral("Старые ссылки, QR-коды и прежний ID перестанут принимать новые запросы. "
                         "Контакты останутся.")}},
        {QStringLiteral("ar"),
         {QStringLiteral("ملفي الشخصي"), QStringLiteral("رمز QR الخاص بي"),
          QStringLiteral("امسح الرمز لإضافتي"), QStringLiteral("مشاركة الملف الشخصي"),
          QStringLiteral("ستتوقف الروابط ورموز QR ومعرّفك القديم عن استقبال الطلبات الجديدة. تبقى "
                         "جهات اتصالك.")}},
        {QStringLiteral("zh_CN"),
         {QStringLiteral("我的资料"), QStringLiteral("我的二维码"), QStringLiteral("扫码添加我"),
          QStringLiteral("分享个人资料"),
          QStringLiteral("旧的链接、二维码和旧 ID 将不再接收新的请求。联系人会保留。")}},
    };
    for (const Words& language : all) {
        Translator::translate(language.language);
        for (int i = 0; i < texts.size(); ++i) {
            QCOMPARE(AirStrings::text(texts.at(i)), language.words.at(i));
        }
    }
    Translator::translate(QStringLiteral("en"));
}

void TestAirYouPage::wordsStandAtTheStartEdge()
{
    FakeProfileInfo info;
    AirYouPage page(info);
    auto* const file = named<QLabel>(&page, "youFileName");
    auto* const keyLabel = named<QLabel>(&page, "youKey");
    const auto edge = [](QLabel* label) {
        return int(label->alignment() & Qt::AlignHorizontal_Mask);
    };
    QCOMPARE(edge(file), int(Qt::AlignLeft | Qt::AlignAbsolute));
    // Right to left the file name, in Latin letters, stands at the right with the words around it,
    // not at the far edge its script would put it at; the parts of the ID still read from the left.
    page.setLayoutDirection(Qt::RightToLeft);
    QCOMPARE(edge(file), int(Qt::AlignRight | Qt::AlignAbsolute));
    QCOMPARE(edge(keyLabel), int(Qt::AlignLeft | Qt::AlignAbsolute));
    page.setLayoutDirection(Qt::LeftToRight);
    QCOMPARE(edge(file), int(Qt::AlignLeft | Qt::AlignAbsolute));
}

/**
 * KHANDAQ (task 20): the page in both themes, wide and narrow, left to right and in Arabic, drawn
 * offscreen into the folder KHANDAQ_YOU_SHOTS names.
 */
void TestAirYouPage::screenshots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_YOU_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_YOU_SHOTS names no folder for the pictures");
    }
    // A Settings reads and writes the settings file of the Khandaq of this computer: it is made
    // only when that file lies in the home of the test.
    const QString settingsFolder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !settingsFolder.startsWith(home + QLatin1Char('/'))) {
        QSKIP("The settings would not stay in the test's home");
    }
    QVERIFY(QDir().mkpath(folder));
    settings.reset(new Settings(messages));
    for (const bool dark : {false, true}) {
        settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
        AirStyle::instance().follow(*settings, style, nullptr);
        QCOMPARE(AirStyle::instance().isDark(), dark);
        for (const QString& language : {QStringLiteral("en"), QStringLiteral("ar")}) {
            Translator::translate(language);
            for (const QSize& size : {QSize(1100, 900), QSize(560, 900)}) {
                FakeProfileInfo info;
                AirYouPage page(info);
                page.setNetwork(Air::NetworkState::Direct);
                page.resize(size);
                page.show();
                QCoreApplication::processEvents();
                const QString path = QDir(folder).filePath(
                    QStringLiteral("you-%1-%2-%3.png")
                        .arg(QLatin1String(dark ? "dark" : "light"), language)
                        .arg(size.width()));
                QVERIFY2(page.grab().save(path), qPrintable(path));
            }
        }
    }
    Translator::translate(QStringLiteral("en"));
    settings->setThemeMode(Settings::ThemeMode::Light);
    AirStyle::instance().follow(*settings, style, nullptr);
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // KHANDAQ (task 20): the themes of the pictures come from a Settings, which reads and writes the
    // settings of the home folder: the test gets a home of its own, which goes with it.
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    AirStyle::installFonts();
    TestAirYouPage test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "airyoupage_test.moc"
