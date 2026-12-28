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

#include "src/widget/air/airdossier.h"
#include "src/model/air/airattachments.h"
#include "src/model/air/airconversation.h"
#include "src/model/air/airsounds.h"
#include "src/model/names/namerules.h"
#include "src/widget/air/airattachmentspanel.h"
#include "src/widget/air/airchatparts.h"
#include "src/widget/air/airmutemenu.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/translator.h"

#include <QApplication>
#include <QDateTime>
#include <QDesktopServices>
#include <QDir>
#include <QFile>
#include <QImage>
#include <QLabel>
#include <QList>
#include <QScrollArea>
#include <QSignalSpy>
#include <QTemporaryDir>
#include <QUrl>
#include <QtTest/QtTest>

#include <algorithm>

namespace {

/** The row of Attachments for the file called name: a screen reader hears its name first. */
QAbstractButton* fileRow(const AirAttachmentsPanel& panel, const QString& name)
{
    for (QAbstractButton* const row :
         panel.findChildren<QAbstractButton*>(QStringLiteral("attachmentFile"))) {
        if (row->isVisible() && row->accessibleName().startsWith(Names::isolate(name) + QLatin1String(", "))) {
            return row;
        }
    }
    return nullptr;
}

/** The files given as a conversation gives them, the newest first. */
Air::AttachmentList::Read sourceOf(const QVector<Air::Attachment>& files)
{
    // KHANDAQ (MED-29): these reads never fail, so they leave the flag of a failure alone.
    return [files](const Air::AttachmentPlace& place, int count, bool*) {
        QVector<Air::Attachment> page;
        for (const Air::Attachment& file : files) {
            if (page.size() < count && Air::standsBefore(file, place, false)) {
                page.append(file);
            }
        }
        return page;
    };
}

/** What widget paints of itself, on white. */
QImage drawing(QWidget& widget)
{
    QImage image(widget.size(), QImage::Format_ARGB32_Premultiplied);
    image.fill(Qt::white);
    widget.render(&image, QPoint(), QRegion(), QWidget::DrawChildren);
    return image;
}

Air::Attachment attachment(qint64 order, const QString& name, const QString& path, qint64 size)
{
    Air::Attachment file;
    file.order = order;
    file.timeMs = 1795867200000 + order * 60000;
    file.name = name;
    file.path = path;
    file.size = size;
    return file;
}

/** The dossier of Omar, open, with the files given, in a window of its own. */
void openWith(QWidget& host, AirDossier& dossier, const QVector<Air::Attachment>& files)
{
    AirDossierInfo info;
    info.name = QStringLiteral("Omar");
    dossier.setInfo(info);
    dossier.attachments()->setSource(sourceOf(files));
    host.resize(900, 700);
    host.show();
    dossier.open();
}

} // namespace

/** Takes the place of the system for file links: a file opened directly lands here, unopened. */
class DirectOpens : public QObject
{
    Q_OBJECT
public:
    QList<QUrl> urls;

public slots:
    void open(const QUrl& url)
    {
        urls.append(url);
    }
};

class TestAirDossier : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void init();
    void cleanupTestCase();
    void receivedFileIsHandedToTheChat();
    void fileThatIsNotHereCannotBeOpened();
    void aLongStatusShowsInFull_data();
    void aLongStatusShowsInFull();
    void copyIsTheWholeIdOnceItIsKnown();
    void noLinkAndNobodyOnlineNowWhileOurNodeIsNotOnline();
    void theDossierSaysTheLinkAndTheKeyOnceAndNoDay();
    void clearHistoryAsksAndNamesWhatIsNotSentYet();
    void muteNotificationsOpensTheMenuOfTheBell();
    void wallpaperSaysTheChatsOwnOrSameAsAllChats();
    void autoDeleteSaysTheTimerAndWhatThePersonIsTold();
    void dossierShots();

private:
    DirectOpens directOpens;
};

void TestAirDossier::initTestCase()
{
    // The translations are a static library of their own: its resources come in by hand.
    Q_INIT_RESOURCE(translations);
    QDesktopServices::setUrlHandler(QStringLiteral("file"), &directOpens, "open");
    // The guard holds only while Qt hands file links to it; a file that does not exist tells.
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    QDesktopServices::openUrl(QUrl::fromLocalFile(dir.filePath(QStringLiteral("absent.txt"))));
    QCOMPARE(directOpens.urls.size(), 1);
}

void TestAirDossier::init()
{
    directOpens.urls.clear();
}

void TestAirDossier::cleanupTestCase()
{
    QDesktopServices::unsetUrlHandler(QStringLiteral("file"));
}

/**
 * A file in Attachments came from someone else: the dossier hands its path to the chat, which
 * opens it as the transcript does and asks before an executable. Clicking it must not open the
 * file straight away. KHANDAQ (parity MSG-14, 02.12.2026): the "Files" section of the dossier
 * listed the latest files itself; its one button "Attachments" opens all of them now, as on iOS.
 */
void TestAirDossier::receivedFileIsHandedToTheChat()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("setup.command"));
    QFile file(path);
    QVERIFY(file.open(QIODevice::WriteOnly));
    QCOMPARE(file.write("exit 0\n"), qint64(7));
    file.close();

    QWidget host;
    AirDossier dossier(&host);
    openWith(host, dossier, {attachment(1, QStringLiteral("setup.command"), path, 7)});
    auto* const button = dossier.findChild<AirButton*>(QStringLiteral("dossierAttachments"));
    QVERIFY(button != nullptr);
    QCOMPARE(button->text(), AirStrings::text(AirStrings::Text::AttachmentsTitle));
    button->click();
    QVERIFY(dossier.attachments()->isOpen());
    // KHANDAQ (MED-29): it opens on Photos and videos; a file stands in Files.
    dossier.attachments()->showTab(Air::ChatGallery::Tab::Files);

    QAbstractButton* const row = fileRow(*dossier.attachments(), QStringLiteral("setup.command"));
    QVERIFY(row != nullptr);
    QVERIFY(row->isEnabled());
    QSignalSpy requests(&dossier, &AirDossier::fileOpenRequested);
    row->click();
    QCOMPARE(requests.count(), 1);
    QCOMPARE(requests.at(0).at(0).toString(), path);
    QVERIFY(directOpens.urls.isEmpty());
}

/**
 * A file that was not received yet, or was moved away, is listed and opens nothing. KHANDAQ
 * (MED-29, docs/CHAT-GALLERY.md section 6 item 5): a click on it asks for its message.
 */
void TestAirDossier::fileThatIsNotHereCannotBeOpened()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());

    QWidget host;
    AirDossier dossier(&host);
    Air::Attachment incoming = attachment(1, QStringLiteral("incoming.pdf"), QString(), 10);
    incoming.transfer = Air::ChatGallery::Transfer::Offered;
    openWith(host, dossier,
             {attachment(2, QStringLiteral("moved.pdf"), dir.filePath(QStringLiteral("moved.pdf")), 10),
              incoming});
    dossier.findChild<AirButton*>(QStringLiteral("dossierAttachments"))->click();
    dossier.attachments()->showTab(Air::ChatGallery::Tab::Files);
    int messagesAsked = 0;
    QObject::connect(dossier.attachments(), &AirAttachmentsPanel::messageRequested, &dossier,
                     [&messagesAsked](const Air::Attachment&) { ++messagesAsked; });

    QSignalSpy requests(&dossier, &AirDossier::fileOpenRequested);
    const QVector<QPair<QString, AirStrings::Text>> rows{
        {QStringLiteral("moved.pdf"), AirStrings::Text::AttachmentsGone},
        {QStringLiteral("incoming.pdf"), AirStrings::Text::AttachmentsNotDownloaded}};
    for (const QPair<QString, AirStrings::Text>& file : rows) {
        QAbstractButton* const row = fileRow(*dossier.attachments(), file.first);
        QVERIFY2(row != nullptr, qPrintable(file.first));
        // Whether a file is here is read off the main thread.
        QTRY_VERIFY2(row->accessibleName().endsWith(QStringLiteral(", ")
                                                    + AirStrings::text(file.second)),
                     qPrintable(row->accessibleName()));
        row->click();
    }
    QCOMPARE(requests.count(), 0);
    QCOMPARE(messagesAsked, 2);
    QVERIFY(directOpens.urls.isEmpty());
}

void TestAirDossier::aLongStatusShowsInFull_data()
{
    QTest::addColumn<int>("width");
    QTest::addColumn<QString>("status");
    // Whether a wrapped QLabel holds every word of it on a line as wide as the status.
    QTest::addColumn<bool>("wordsFit");
    const QString words =
        QStringLiteral("Out of the office until Monday, write here and I answer in the evening. ")
            .repeated(6)
            .trimmed();
    const QString lines = QStringLiteral("First line\nSecond line\nThird line\nFourth line");
    const QString arabic =
        QStringLiteral("نلتقي بعد صلاة العصر عند البوابة، اكتب لي هنا. ").repeated(5).trimmed();
    const QString link =
        QStringLiteral("Channel: https://example.org/") + QStringLiteral("abcdefghij").repeated(24);
    const QString key = QString(240, QLatin1Char('7'));
    for (const int width : {420, 900}) {
        QTest::addRow("words, %d px", width) << width << words << true;
        QTest::addRow("lines, %d px", width) << width << lines << true;
        QTest::addRow("Arabic words, %d px", width) << width << arabic << true;
        QTest::addRow("a link, %d px", width) << width << link << false;
        QTest::addRow("one long word, %d px", width) << width << key << false;
    }
}

/**
 * KHANDAQ (inbox #62): the status message of the person shows in full, however long, in a narrow
 * panel and a wide one. Words wrap on the lines a wrapped QLabel gives them, and look as they do
 * in it; a word too long for a line, a link, breaks where it must, instead of making the page
 * wider than the panel, which cut it, and the Rename button, at the edge.
 */
void TestAirDossier::aLongStatusShowsInFull()
{
    QFETCH(int, width);
    QFETCH(QString, status);
    QFETCH(bool, wordsFit);
    QWidget host;
    host.resize(width, 900);
    AirDossier dossier(&host);
    AirDossierInfo info;
    info.name = QStringLiteral("Omar");
    info.statusMessage = status;
    dossier.setInfo(info);
    host.show();
    dossier.open();

    QLabel* shown = nullptr;
    for (QLabel* const label : dossier.findChildren<QLabel*>()) {
        if (label->text() == status) {
            shown = label;
        }
    }
    QVERIFY(shown != nullptr);
    QTRY_VERIFY(shown->isVisible());
    // A layout takes a change in through posted events, each of which can post the next.
    for (int round = 0; round < 10; ++round) {
        QCoreApplication::processEvents();
    }
    const QScrollArea* const scroller = dossier.findChild<QScrollArea*>();
    QVERIFY(scroller != nullptr);
    const QWidget* const view = scroller->viewport();
    QVERIFY2(scroller->widget()->width() <= view->width(), "The page is wider than the panel");
    const QRect place(shown->mapTo(view, QPoint(0, 0)), shown->size());
    QVERIFY2(place.left() >= 0 && place.right() < view->width(), "The status leaves the panel");
    QVERIFY2(shown->minimumSizeHint().width() <= shown->width(), "A word is cut at the edge");
    QVERIFY2(shown->height() >= shown->heightForWidth(shown->width()), "Lines are cut");

    // The same words in a wrapped QLabel of the same size, font, colour and alignment.
    QLabel label;
    label.setTextFormat(Qt::PlainText);
    label.setWordWrap(true);
    label.setFont(shown->font());
    label.setPalette(shown->palette());
    label.setStyleSheet(shown->styleSheet());
    label.setAlignment(shown->alignment());
    label.setText(status);
    label.resize(shown->size());
    QCOMPARE(label.minimumSizeHint().width() <= shown->width(), wordsFit);
    if (wordsFit) {
        QCOMPARE(shown->heightForWidth(shown->width()), label.heightForWidth(shown->width()));
        QCOMPARE(drawing(*shown), drawing(label));
    }
}

/**
 * KHANDAQ (29.11.2026): Copy is "Copy ID" once the contact's whole ID is known, and "Copy key" with
 * the line that the ID comes until then (DESIGN-contact-ids.md §2). Nothing is copied here: the
 * button and the line are what the person sees.
 */
void TestAirDossier::copyIsTheWholeIdOnceItIsKnown()
{
    using AirStrings::Text;
    QWidget host;
    AirDossier dossier(&host);
    AirDossierInfo info;
    info.name = QStringLiteral("Omar");
    info.publicKey = QString(64, QLatin1Char('5'));
    dossier.setInfo(info);
    auto* const copy = dossier.findChild<AirButton*>(QStringLiteral("dossierCopy"));
    auto* const later = dossier.findChild<QLabel*>(QStringLiteral("dossierIdLater"));
    if (!copy || !later) {
        QFAIL("The dossier has no Copy button or no line under it");
    }
    QCOMPARE(copy->text(), AirStrings::text(Text::DossierCopyKey));
    QVERIFY(!later->isHidden());
    QCOMPARE(later->text(), AirStrings::text(Text::DossierIdLater));

    info.address = info.publicKey + QStringLiteral("DEADBEEF0000");
    dossier.setInfo(info);
    QCOMPARE(copy->text(), AirStrings::text(Text::YouCopyId));
    QVERIFY(later->isHidden());

    // Their ID gone again (the contact removed and added by their key): the key, and the line.
    info.address.clear();
    dossier.setInfo(info);
    QCOMPARE(copy->text(), AirStrings::text(Text::DossierCopyKey));
    QVERIFY(!later->isHidden());
}

/**
 * KHANDAQ (UX-1, 03.12.2026, head-and-field, "Our own node is off or connecting"): toxcore counts a
 * contact online for a while after the network goes. While our own node is not online the dossier
 * says no link, as the header says no presence.
 */
void TestAirDossier::noLinkAndNobodyOnlineNowWhileOurNodeIsNotOnline()
{
    using AirStrings::Text;
    QWidget host;
    AirDossier dossier(&host);
    AirDossierInfo info;
    info.name = QStringLiteral("Omar");
    info.publicKey = QString(64, QLatin1Char('5'));
    info.link = Air::LinkState::Direct;
    info.locale = QLocale(QLocale::English);
    const auto says = [&dossier](const QString& text) {
        const QList<QLabel*> labels = dossier.findChildren<QLabel*>();
        return std::any_of(labels.cbegin(), labels.cend(),
                           [&text](const QLabel* label) { return label->text() == text; });
    };

    dossier.setInfo(info);
    QVERIFY(says(AirStrings::text(Text::DossierLinkDirect)));
    for (const Air::NetworkState self : {Air::NetworkState::Offline, Air::NetworkState::Connecting,
                                         Air::NetworkState::Restricted}) {
        info.network = self;
        dossier.setInfo(info);
        QVERIFY(says(AirStrings::text(Text::DossierLinkNone)));
        QVERIFY(!says(AirStrings::text(Text::DossierLinkDirect)));
    }
    info.network = Air::NetworkState::Relay;
    dossier.setInfo(info);
    QVERIFY(says(AirStrings::text(Text::DossierLinkDirect)));
}

/**
 * KHANDAQ (task 19A, 03.12.2026): the dossier is the one place of the link, and it shows the key
 * once, under Key, which the key check points to: no strip of the last 24 hours, no best time to
 * write, no second copy of the key in the key check.
 */
void TestAirDossier::theDossierSaysTheLinkAndTheKeyOnceAndNoDay()
{
    using AirStrings::Text;
    QWidget host;
    host.resize(1100, 700);
    AirDossier dossier(&host);
    AirDossierInfo info;
    info.name = QStringLiteral("Omar");
    info.publicKey =
        QStringLiteral("7F3A91C05D2E8B4416A9C3E07D5F2B8164E0A3C9D7B25F1E8A4C6D0B3F9E2A71");
    info.link = Air::LinkState::Relay;
    info.locale = QLocale(QLocale::English);
    dossier.setInfo(info);

    const QList<QWidget*> parts = dossier.findChildren<QWidget*>();
    for (const QWidget* const part : parts) {
        QVERIFY2(!part->inherits("AirDayStrip"), "the dossier has a day strip");
    }
    const QList<QLabel*> labels = dossier.findChildren<QLabel*>();
    const auto shown = [&labels](const QString& text) {
        return std::count_if(labels.cbegin(), labels.cend(),
                             [&text](const QLabel* label) { return label->text() == text; });
    };
    QCOMPARE(shown(QStringLiteral("Last 24 hours")), 0);
    QCOMPARE(shown(Air::keyLines(info.publicKey)), 1);
    // The link stays here: its title and its words.
    QCOMPARE(shown(AirStrings::text(Text::DossierLinkTitle)), 1);
    QCOMPARE(shown(AirStrings::text(Text::DossierLinkRelay)), 1);
    QCOMPARE(shown(AirStrings::text(Text::DossierKeyTitle)), 1);
}

/**
 * KHANDAQ (task 19C, CNT-12): Clear history, under Files, asks once, as a group's does; when
 * messages of ours still wait for the person the question says how many will not be sent, and
 * says nothing of it when none do. Only the confirmation clears, and the dossier closes.
 */
void TestAirDossier::clearHistoryAsksAndNamesWhatIsNotSentYet()
{
    using AirStrings::Text;
    QWidget host;
    host.resize(1100, 900);
    auto* const dossier = new AirDossier(&host);
    AirDossierInfo info;
    info.name = QStringLiteral("Omar");
    dossier->setInfo(info);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    dossier->open();
    const auto openDialog = [&host]() -> AirDialog* {
        for (AirDialog* const dialog : host.findChildren<AirDialog*>()) {
            if (dialog->isVisible()) {
                return dialog;
            }
        }
        return nullptr;
    };
    const auto says = [](const QWidget* dialog, const QString& text) {
        for (const QLabel* const label : dialog->findChildren<QLabel*>()) {
            if (label->isVisibleTo(dialog) && label->text() == text) {
                return true;
            }
        }
        return false;
    };
    auto* const clear = dossier->findChild<AirButton*>(QStringLiteral("dossierClearHistory"));
    if (!clear) {
        QFAIL("The dossier has no Clear history");
    }
    QCOMPARE(clear->text(), AirStrings::text(Text::DossierClearHistory));
    QSignalSpy clears(dossier, &AirDossier::clearHistoryRequested);

    // Nothing waits: the question says what clearing does, and only that.
    const QString plain = AirStrings::text(Text::DossierClearHistoryMessage);
    QCOMPARE(AirDossier::clearHistoryMessage(0), plain);
    clear->click();
    AirDialog* dialog = openDialog();
    QVERIFY(dialog);
    QVERIFY(says(dialog, AirStrings::text(Text::DossierClearHistoryTitle)));
    QVERIFY(says(dialog, plain));
    dialog->findChild<AirButton*>(QStringLiteral("dialogCancel"))->click();
    QCOMPARE(clears.count(), 0);
    QVERIFY(dossier->isOpen());

    // Three wait: the question names them.
    info.waiting = 3;
    dossier->setInfo(info);
    const QString named = AirDossier::clearHistoryMessage(3);
    QVERIFY(named.startsWith(plain));
    QVERIFY(named.endsWith(AirStrings::text(Text::DossierClearHistoryWaiting, 3)));
    QVERIFY(named.contains(AirStrings::appNumber(3)));
    clear->click();
    dialog = openDialog();
    QVERIFY(dialog);
    QVERIFY(says(dialog, named));
    QVERIFY(!says(dialog, plain));
    dialog->findChild<AirButton*>(QStringLiteral("dialogConfirm"))->click();
    QCOMPARE(clears.count(), 1);
    QVERIFY(!dossier->isOpen());
}

/**
 * KHANDAQ (task 19C, CNT-14): Notifications in the dossier is Mute notifications, which asks the
 * chat for the menu of the list and of the bell, in place of a switch that only muted for good.
 * KHANDAQ (10.12.2026): the line under it says how things stand, until when a mute lasts too.
 */
void TestAirDossier::muteNotificationsOpensTheMenuOfTheBell()
{
    using AirStrings::Text;
    QWidget host;
    host.resize(1100, 900);
    auto* const dossier = new AirDossier(&host);
    AirDossierInfo info;
    info.name = QStringLiteral("Omar");
    dossier->setInfo(info);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    dossier->open();

    QVERIFY(dossier->findChildren<AirSwitch*>().isEmpty());
    auto* const mute = dossier->findChild<AirButton*>(QStringLiteral("dossierNotifications"));
    if (!mute) {
        QFAIL("The dossier has no Mute notifications");
    }
    QCOMPARE(mute->text(), AirStrings::text(Text::MuteNotifications));
    const auto noteShown = [dossier](const QString& words) {
        for (const QLabel* const label : dossier->findChildren<QLabel*>()) {
            if (label->text() == words) {
                return label->isVisibleTo(dossier);
            }
        }
        return false;
    };
    QVERIFY(noteShown(AirStrings::text(Text::NotificationsOn)));

    QSignalSpy asked(dossier, &AirDossier::notificationsMenuRequested);
    mute->click();
    QCOMPARE(asked.count(), 1);
    // Under the button, where its menu opens.
    const QPoint at = asked.at(0).at(0).toPoint();
    QCOMPARE(at, mute->mapToGlobal(QPoint(0, mute->height())));

    info.mutedUntil = Air::Sounds::mutedForever;
    dossier->setInfo(info);
    QVERIFY(noteShown(AirStrings::text(Text::NotificationsMuted)));
    // For a time: until when, and the line goes back to On by itself once it ends.
    const QDateTime soon = QDateTime::currentDateTime().addSecs(2);
    info.mutedUntil = soon.toSecsSinceEpoch();
    dossier->setInfo(info);
    QVERIFY(noteShown(AirMuteMenu::stateText(info.mutedUntil, QString(),
                                             QDateTime::currentSecsSinceEpoch(),
                                             Translator::locale())));
    QVERIFY(!noteShown(AirStrings::text(Text::NotificationsOn)));
    QTRY_VERIFY_WITH_TIMEOUT(noteShown(AirStrings::text(Text::NotificationsOn)), 5000);
}

/**
 * KHANDAQ (task 16, stage 3, part 2): Wallpaper, a section right after Notifications: its button
 * says the chat's own wallpaper by the names of the row of Appearance, or Same as all chats, and
 * asks the chat for its Wallpaper page as the dossier folds away.
 */
void TestAirDossier::wallpaperSaysTheChatsOwnOrSameAsAllChats()
{
    using AirStrings::Text;
    QWidget host;
    host.resize(1100, 900);
    auto* const dossier = new AirDossier(&host);
    AirDossierInfo info;
    info.name = QStringLiteral("Omar");
    dossier->setInfo(info);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    dossier->open();
    auto* const wallpaper = dossier->findChild<AirButton*>(QStringLiteral("dossierWallpaper"));
    if (!wallpaper) {
        QFAIL("The dossier has no Wallpaper");
    }
    QCOMPARE(wallpaper->text(), QStringLiteral("Same as all chats"));
    QCOMPARE(wallpaper->accessibleName(), QStringLiteral("Wallpaper"));
    info.wallpaper = QStringLiteral("Khatam");
    dossier->setInfo(info);
    QCOMPARE(wallpaper->text(), QStringLiteral("Khatam"));
    QCOMPARE(wallpaper->accessibleDescription(), QStringLiteral("Khatam"));
    bool titled = false;
    for (const QLabel* const label : dossier->findChildren<QLabel*>()) {
        titled = titled || label->text() == QStringLiteral("Wallpaper");
    }
    QVERIFY(titled);
    // Right after Notifications, before the key check.
    const auto top = [dossier](const char* name) {
        const QWidget* const widget = dossier->findChild<QWidget*>(QLatin1String(name));
        return widget ? widget->mapTo(dossier, QPoint()).y() : -1;
    };
    QVERIFY(top("dossierWallpaper") > top("dossierNotifications"));
    QVERIFY(top("dossierWallpaper") < top("dossierCopy"));

    QSignalSpy asked(dossier, &AirDossier::wallpaperRequested);
    wallpaper->click();
    QCOMPARE(asked.count(), 1);
    QVERIFY(!dossier->isOpen());
    Translator::translate(QStringLiteral("ru"));
    info.wallpaper.clear();
    dossier->setInfo(info);
    QCOMPARE(wallpaper->text(), QStringLiteral("Как у всех чатов"));
    Translator::translate(QStringLiteral("en"));
}

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md sections 9 and 11): Auto-delete messages, after the rows of
 * notifications: its value (Off, 1 week), the choices it asks the chat for under it, and under it
 * while our change is not confirmed `waiting`, which turns `unsupported` when its minute ends.
 */
void TestAirDossier::autoDeleteSaysTheTimerAndWhatThePersonIsTold()
{
    QWidget host;
    host.resize(1100, 900);
    auto* const dossier = new AirDossier(&host);
    AirDossierInfo info;
    info.name = QStringLiteral("Omar");
    dossier->setInfo(info);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    dossier->open();
    auto* const row = dossier->findChild<AirButton*>(QStringLiteral("dossierAutoDelete"));
    auto* const note = dossier->findChild<QLabel*>(QStringLiteral("dossierAutoDeleteNote"));
    if (!row || !note) {
        QFAIL("The dossier has no Auto-delete messages");
    }
    QCOMPARE(row->text(), QStringLiteral("Off"));
    QCOMPARE(row->accessibleName(), QStringLiteral("Auto-delete messages"));
    QVERIFY(!note->isVisible());
    const auto top = [dossier](const char* name) {
        const QWidget* const widget = dossier->findChild<QWidget*>(QLatin1String(name));
        return widget ? widget->mapTo(dossier, QPoint()).y() : -1;
    };
    QVERIFY(top("dossierAutoDelete") > top("dossierNotifications"));
    QVERIFY(top("dossierAutoDelete") < top("dossierWallpaper"));

    info.autoDelete = 7 * 24 * 3600;
    info.autoDeleteNotice = Air::AutoDelete::Notice::Waiting;
    info.autoDeleteNoticeTurnsAtMs = QDateTime::currentMSecsSinceEpoch() + 300;
    dossier->setInfo(info);
    QCOMPARE(row->text(), QStringLiteral("1 week"));
    QCOMPARE(row->accessibleDescription(), QStringLiteral("1 week"));
    QVERIFY(note->isVisible());
    QCOMPARE(note->text(), Names::isolate(QStringLiteral("Omar")) + QStringLiteral(" gets this when they are online."));
    // A minute online without an answer: their app does not support it, with nothing else to run.
    QTRY_COMPARE_WITH_TIMEOUT(note->text(),
                              Names::isolate(QStringLiteral("Omar"))
                                  + QStringLiteral("'s app does not support auto-delete: messages stay on their device."),
                              3000);
    info.autoDeleteNotice = Air::AutoDelete::Notice::None;
    dossier->setInfo(info);
    QVERIFY(!note->isVisible());

    QSignalSpy asked(dossier, &AirDossier::autoDeleteMenuRequested);
    row->click();
    QCOMPARE(asked.count(), 1);
    // The choices open under the row, the dossier stays.
    QVERIFY(dossier->isOpen());
}

/** The dossier with its Wallpaper, of a chat with its own and of one with none, into KHANDAQ_THEME_SHOTS. */
void TestAirDossier::dossierShots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_THEME_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_THEME_SHOTS names no folder for the pictures");
    }
    QVERIFY(QDir().mkpath(folder));
    for (const char* const language : {"en", "ar"}) {
        Translator::translate(QLatin1String(language));
        for (const bool own : {true, false}) {
            QWidget host;
            host.setLayoutDirection(QLatin1String(language) == QLatin1String("ar") ? Qt::RightToLeft
                                                                                    : Qt::LeftToRight);
            auto* const dossier = new AirDossier(&host);
            AirDossierInfo info;
            info.name = QStringLiteral("Omar");
            info.publicKey = QStringLiteral("A1B2C3D4").repeated(8);
            info.wallpaper = own ? AirStrings::patternName(AirTokens::Backgrounds::Pattern::Khatam)
                                 : QString();
            dossier->setInfo(info);
            host.resize(1000, 760);
            host.show();
            QVERIFY(QTest::qWaitForWindowExposed(&host));
            dossier->open();
            QTest::qWait(400);
            QVERIFY(host.grab().save(QDir(folder).filePath(
                QStringLiteral("dossier-%1-%2.png")
                    .arg(QLatin1String(language), own ? QStringLiteral("own") : QStringLiteral("all")))));
        }
    }
    Translator::translate(QStringLiteral("en"));
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    TestAirDossier test;
    return QTest::qExec(&test, argc, argv);
}

#include "airdossier_test.moc"
