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

// KHANDAQ (parity MSG-14, 02.12.2026): Attachments, the files, the audio and the voice messages of
// one conversation, opened from the dossier of a person and of a group, as on iOS.
#include "src/widget/air/airattachmentspanel.h"
#include "src/model/air/airalbum.h"
#include "src/model/air/airattachments.h"
#include "src/model/air/airvideomessage.h"
#include "src/model/names/namerules.h"
#include "src/widget/air/airdossier.h"
#include "src/widget/air/airgroupdossier.h"
#include "src/widget/air/airmediaparts.h"
#include "src/widget/air/airpanels.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/tool/imageviewerwidget.h"
#include "src/widget/translator.h"

#include <QApplication>
#include <QContextMenuEvent>
#include <QDateTime>
#include <QDesktopServices>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QFileInfo>
#include <QImage>
#include <QLabel>
#include <QLayout>
#include <QMenu>
#include <QScrollArea>
#include <QScrollBar>
#include <QSignalSpy>
#include <QStyle>
#include <QTemporaryDir>
#include <QTimer>
#include <QUrl>
#include <QtTest/QtTest>

#include <algorithm>

using Air::ChatGallery::Tab;
using Air::ChatGallery::Transfer;
using AirStrings::Text;

namespace {

/** 12.11.2026, 15:32, in the time of the computer. */
qint64 novemberAfternoon()
{
    return QDateTime(QDate(2026, 11, 12), QTime(15, 32)).toMSecsSinceEpoch();
}

Air::Attachment attachment(qint64 order, const QString& name, const QString& path,
                           qint64 size = 1200)
{
    Air::Attachment file;
    file.order = order;
    file.timeMs = novemberAfternoon() + order * 60000;
    file.name = name;
    file.path = path;
    file.size = size;
    return file;
}

/**
 * The files of a conversation, the newest first, as a log gives them; a file put in front of the
 * others came last. reads counts how often it was asked; while broken, its store is not read.
 */
struct Conversation
{
    QVector<Air::Attachment> files;
    int reads = 0;
    bool broken = false;

    Air::AttachmentList::Read read()
    {
        return [this](const Air::AttachmentPlace& place, int count, bool* failed) {
            ++reads;
            QVector<Air::Attachment> page;
            if (broken) {
                if (failed) {
                    *failed = true;
                }
                return page;
            }
            for (const Air::Attachment& file : files) {
                if (page.size() < count && Air::standsBefore(file, place, false)) {
                    page.append(file);
                }
            }
            return page;
        };
    }
};

/**
 * KHANDAQ (MED-29): the tiles of a day's block where they stand, top to bottom, from the start
 * edge; those on their way out left out.
 */
QList<QWidget*> tilesOf(const QWidget* block)
{
    QList<QWidget*> tiles;
    for (QWidget* const tile : block->findChildren<QWidget*>(QStringLiteral("attachmentTile"))) {
        if (!tile->isHidden()) {
            tiles.append(tile);
        }
    }
    const bool rightToLeft = block->layoutDirection() == Qt::RightToLeft;
    std::stable_sort(tiles.begin(), tiles.end(), [rightToLeft](QWidget* a, QWidget* b) {
        if (a->y() != b->y()) {
            return a->y() < b->y();
        }
        return rightToLeft ? a->geometry().right() > b->geometry().right() : a->x() < b->x();
    });
    return tiles;
}

/**
 * The items of the tab in the order they stand, top to bottom: the rows, or the tiles of each
 * day; the marks of the days left out (KHANDAQ, MED-29).
 */
QList<QWidget*> rowsOf(const AirAttachmentsPanel& panel)
{
    QList<QWidget*> rows;
    const auto* const holder = panel.findChild<QWidget*>(QStringLiteral("attachmentsRows"));
    if (!holder || !holder->layout()) {
        return rows;
    }
    for (int index = 0; index < holder->layout()->count(); ++index) {
        QWidget* const row = holder->layout()->itemAt(index)->widget();
        if (!row || row->objectName() == QLatin1String("attachmentsDay")) {
            continue;
        }
        if (row->objectName() == QLatin1String("attachmentsBlock")) {
            rows << tilesOf(row);
        } else {
            rows.append(row);
        }
    }
    return rows;
}

/**
 * The name a row is heard by: of a file, its words up to the first comma after the isolated name;
 * of a note, the name its player says; of a voice message, a circle or a tile, its first words.
 */
QString heardName(QWidget* row)
{
    if (row->objectName() == QLatin1String("attachmentFile")) {
        const QString spoken = row->accessibleName();
        const int end = spoken.indexOf(QChar(0x2069));
        return spoken.mid(1, end - 1);
    }
    if (row->objectName() != QLatin1String("attachmentNote")) {
        return row->accessibleName().section(QStringLiteral(", "), 0, 0);
    }
    const auto* const note = row->findChild<AirVoiceNote*>();
    return note ? note->spokenText().section(QStringLiteral(", "), 0, 0) : QString();
}

QStringList heardNames(const AirAttachmentsPanel& panel)
{
    QStringList names;
    for (QWidget* const row : rowsOf(panel)) {
        names.append(heardName(row));
    }
    return names;
}

QAbstractButton* rowNamed(const AirAttachmentsPanel& panel, const QString& name)
{
    for (QWidget* const row : rowsOf(panel)) {
        if (heardName(row) == name) {
            return qobject_cast<QAbstractButton*>(row);
        }
    }
    return nullptr;
}

AirSegment* tabsOf(const AirAttachmentsPanel& panel)
{
    return panel.findChild<AirSegment*>(QStringLiteral("attachmentsTabs"));
}

/** KHANDAQ (MED-29): it opens on Photos and videos; then Files, as a click on its tab. */
void openOnFiles(AirAttachmentsPanel* panel)
{
    panel->openOnMedia();
    panel->showTab(Tab::Files);
}

/** Whether a row offers "Show in folder": a file that is here. */
bool showsFolder(QWidget* row)
{
    const auto* const folder = row->findChild<AirButton*>(QStringLiteral("attachmentFolder"));
    return folder && folder->isVisibleTo(row);
}

/**
 * KHANDAQ (MED-29): the marks of the days and the names of the items of the tab, in the order
 * they stand: "day " and its words for a mark.
 */
QStringList standing(const AirAttachmentsPanel& panel)
{
    QStringList said;
    const auto* const holder = panel.findChild<QWidget*>(QStringLiteral("attachmentsRows"));
    for (int index = 0; holder && holder->layout() && index < holder->layout()->count(); ++index) {
        QWidget* const row = holder->layout()->itemAt(index)->widget();
        if (!row) {
            continue;
        }
        if (row->objectName() == QLatin1String("attachmentsDay")) {
            const auto* const mark = qobject_cast<QLabel*>(row);
            said << QStringLiteral("day ") + (mark ? mark->text() : QString());
        } else if (row->objectName() == QLatin1String("attachmentsBlock")) {
            for (QWidget* const tile : tilesOf(row)) {
                said << heardName(tile);
            }
        } else {
            said << heardName(row);
        }
    }
    return said;
}

/** The viewer open now, or null. */
ImageViewerWidget* openViewer()
{
    for (QWidget* const window : QApplication::topLevelWidgets()) {
        auto* const viewer = qobject_cast<ImageViewerWidget*>(window);
        if (viewer && viewer->isVisible()) {
            return viewer;
        }
    }
    return nullptr;
}

/** KHANDAQ (MED-29): the places of the tiles of block, "x,y wxh", in one order. */
QStringList tilePlaces(const QWidget* block)
{
    QStringList places;
    for (const QWidget* const tile : tilesOf(block)) {
        const QRect at = tile->geometry();
        places << QStringLiteral("%1,%2 %3x%4").arg(at.x()).arg(at.y()).arg(at.width()).arg(
            at.height());
    }
    places.sort();
    return places;
}

/** The same of rects laid out from the start edge, as block mirrors them in its direction. */
QStringList wantedPlaces(const QWidget* block, const QVector<QRect>& logical)
{
    QStringList places;
    for (const QRect& rect : logical) {
        const QRect at = QStyle::visualRect(block->layoutDirection(), block->rect(), rect);
        places << QStringLiteral("%1,%2 %3x%4").arg(at.x()).arg(at.y()).arg(at.width()).arg(
            at.height());
    }
    places.sort();
    return places;
}

/** Puts the reader of the pictures of the log back when it goes. */
struct ReaderReset
{
    ~ReaderReset()
    {
        AirAttachmentsPanel::setPictureReader(AirAttachmentsPanel::PictureReader());
    }
};

/** A file of a few bytes at path. */
bool written(const QString& path)
{
    QFile file(path);
    return file.open(QIODevice::WriteOnly) && file.write("0123456789") == 10;
}

/**
 * KHANDAQ (MED-29): the words of the menu of item, opened as a right click opens it; the one that
 * says trigger is chosen. Empty when no menu opened.
 */
QStringList menuOf(QWidget* item, const QString& trigger)
{
    QStringList texts;
    bool seen = false;
    QTimer poll;
    poll.setInterval(10);
    QObject::connect(&poll, &QTimer::timeout, [&texts, &seen, &trigger] {
        auto* const menu = qobject_cast<QMenu*>(QApplication::activePopupWidget());
        if (!menu || seen) {
            return;
        }
        seen = true;
        QAction* picked = nullptr;
        for (QAction* const action : menu->actions()) {
            texts.append(action->text());
            if (action->text() == trigger) {
                picked = action;
            }
        }
        menu->close();
        if (picked) {
            picked->trigger();
        }
    });
    poll.start();
    const QPoint at(4, 4);
    QContextMenuEvent event(QContextMenuEvent::Mouse, at, item->mapToGlobal(at));
    QApplication::sendEvent(item, &event);
    QElapsedTimer waited;
    waited.start();
    while (!seen && waited.elapsed() < 2000) {
        QTest::qWait(10);
    }
    poll.stop();
    return texts;
}

/** Lets the layouts and the reads of the files take what changed in. */
void settle()
{
    for (int round = 0; round < 10; ++round) {
        QCoreApplication::processEvents();
    }
}

} // namespace

/** Takes the place of the system for file links: what would open lands here, unopened. */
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

/** KHANDAQ (MED-29): the files whose message a panel asks for while this lives, in their order. */
class MessageAsks : public QObject
{
    Q_OBJECT
public:
    explicit MessageAsks(AirAttachmentsPanel* panel)
    {
        connect(panel, &AirAttachmentsPanel::messageRequested, this,
                [this](const Air::Attachment& file) { files.append(file); });
    }

    QVector<Air::Attachment> files;
};

class TestAirAttachmentsPanel : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void init();
    void cleanup();
    void cleanupTestCase();

    void theDossierOpensItOnPhotosAndVideosEveryTime();
    void theGroupDossierRowSaysAttachments();
    void theTabsArePhotosFilesAndVoiceAndArrowsMoveAlong();
    void anEmptyTabSaysSo();
    void aFileOpensByClickAndEnterAndShowsItsFolder();
    void aFileThatIsNotHereSaysWhy();
    void escFoldsItBackToTheDossierRow();
    void anOpenPanelHoldsItsFocus();
    void theDossierFoldsItAway();
    void aFileThatComesStandsOnTopWithoutOpeningItAgain();
    void theListReadsOnAtItsEnd();
    void theLineUnderAFileIsInTheDigitsOfTheLanguage();
    void aNameIsIsolatedInWhatIsSaid();
    void rightToLeftTheRowIsMirrored();
    void theItemsStandUnderTheirDaysNewestFirst();
    void theNewestDayIsTheMosaicAndTheOthersTheGrid();
    void aTileSaysItsKindLengthDayAndPreview();
    void anItemThatIsNotHereSaysItsStateAndGoesToItsMessage();
    void aCircleGoesToItsMessageAndAVoiceMessageNamesItsMember();
    void aPhotoOpensTheViewerOverThePicturesThatAreHere();
    void showInChatIsTheMenuOfEveryItem();
    void anItemGoesAtTheEndItsAutoDeleteSet();
    void aReadThatFailsSaysSoWithRetry();

private:
    DirectOpens directOpens;
};

void TestAirAttachmentsPanel::initTestCase()
{
    Q_INIT_RESOURCE(translations);
    Translator::translate(QStringLiteral("en"));
    QDesktopServices::setUrlHandler(QStringLiteral("file"), &directOpens, "open");
}

void TestAirAttachmentsPanel::init()
{
    directOpens.urls.clear();
}

/** KHANDAQ (MED-29): a case that failed in another language leaves the next ones in English. */
void TestAirAttachmentsPanel::cleanup()
{
    Translator::translate(QStringLiteral("en"));
}

void TestAirAttachmentsPanel::cleanupTestCase()
{
    QDesktopServices::unsetUrlHandler(QStringLiteral("file"));
    Translator::translate(QStringLiteral("en"));
    AirAttachmentsPanel::setPictureReader(AirAttachmentsPanel::PictureReader());
}

/**
 * The button "Attachments" of the "Files" section opens the panel over the dossier, as iOS pushes
 * its list. KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 3): on Photos and videos, chosen and
 * with the focus, every time it opens; Files holds the files, audio among them, the newest first.
 */
void TestAirAttachmentsPanel::theDossierOpensItOnPhotosAndVideosEveryTime()
{
    Conversation chat;
    chat.files = {attachment(6, QStringLiteral("talk.m4a"), QStringLiteral("/nowhere/talk.m4a")),
                  attachment(5, QStringLiteral("plan.pdf"), QString()),
                  attachment(4, QStringLiteral("voice_0a1b2c3d.file.m4a"), QString()),
                  attachment(3, QStringLiteral("photo.jpg"), QString()),
                  attachment(1, QStringLiteral("notes.txt"), QString())};
    QWidget host;
    host.resize(900, 700);
    AirDossier dossier(&host);
    AirDossierInfo info;
    info.name = QStringLiteral("Omar");
    dossier.setInfo(info);
    dossier.attachments()->setSource(chat.read());
    host.show();
    host.activateWindow();
    QVERIFY(QTest::qWaitForWindowActive(&host));
    dossier.open();

    auto* const button = dossier.findChild<AirButton*>(QStringLiteral("dossierAttachments"));
    QVERIFY(button != nullptr);
    QVERIFY(button->isVisibleTo(&dossier));
    QCOMPARE(button->text(), QStringLiteral("Attachments"));
    QVERIFY(!dossier.attachments()->isOpen());
    button->click();

    AirAttachmentsPanel* const panel = dossier.attachments();
    QVERIFY(panel->isOpen());
    QCOMPARE(panel->tab(), Tab::Media);
    AirSegment* const tabs = tabsOf(*panel);
    QVERIFY(tabs != nullptr);
    QCOMPARE(tabs->current(), 0);
    QVERIFY(tabs->choice(0)->hasFocus());
    QCOMPARE(heardNames(*panel), QStringList{QStringLiteral("Photo")});
    tabs->choice(1)->click();
    QCOMPARE(panel->tab(), Tab::Files);
    QCOMPARE(heardNames(*panel),
             (QStringList{QStringLiteral("talk.m4a"), QStringLiteral("plan.pdf"),
                          QStringLiteral("notes.txt")}));
    // It stands over the dossier, which stays open under it.
    QVERIFY(dossier.isOpen());
    QCOMPARE(panel->parentWidget(), static_cast<QWidget*>(&dossier));
    QCOMPARE(panel->findChild<QLabel*>()->text(), QStringLiteral("Attachments"));

    // Folded and opened again, it is on Photos and videos again.
    panel->close();
    button->click();
    QVERIFY(panel->isOpen());
    QCOMPARE(panel->tab(), Tab::Media);
    QCOMPARE(tabs->current(), 0);
    QVERIFY(tabs->choice(0)->hasFocus());
}

/**
 * The group dossier opens the same panel from its history, as the iOS row does. KHANDAQ (MED-29,
 * section 1): the row says Attachments, the word of the person's dossier and of the panel.
 */
void TestAirAttachmentsPanel::theGroupDossierRowSaysAttachments()
{
    Conversation chat;
    chat.files = {attachment(2, QStringLiteral("minutes.pdf"), QString()),
                  attachment(1, QStringLiteral("song.mp3"), QString())};
    QWidget host;
    host.resize(900, 700);
    auto* const dossier = new AirGroupDossier(&host);
    AirGroupInfo info;
    info.name = QStringLiteral("Family");
    dossier->setInfo(info);
    dossier->attachments()->setSource(chat.read());
    host.show();
    dossier->open();

    auto* const files = dossier->findChild<AirButton*>(QStringLiteral("groupFiles"));
    QVERIFY(files != nullptr);
    QVERIFY(files->isVisibleTo(dossier));
    QCOMPARE(files->text(), QStringLiteral("Attachments"));
    QSignalSpy opens(dossier, &AirGroupDossier::fileOpenRequested);
    files->click();
    QVERIFY(dossier->attachments()->isOpen());
    QCOMPARE(dossier->attachments()->tab(), Tab::Media);
    QVERIFY(rowsOf(*dossier->attachments()).isEmpty());
    tabsOf(*dossier->attachments())->choice(1)->click();
    QCOMPARE(dossier->attachments()->tab(), Tab::Files);
    QCOMPARE(heardNames(*dossier->attachments()),
             (QStringList{QStringLiteral("minutes.pdf"), QStringLiteral("song.mp3")}));
    QCOMPARE(opens.count(), 0);
}

/**
 * KHANDAQ (MED-29, section 3): Photos and videos, Files and Voice messages, in the words of the
 * phones and in their order; the arrows go from one to the next the way they stand, and Tab goes
 * on from the tab chosen to the rows.
 */
void TestAirAttachmentsPanel::theTabsArePhotosFilesAndVoiceAndArrowsMoveAlong()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString plan = dir.filePath(QStringLiteral("plan.pdf"));
    QFile file(plan);
    QVERIFY(file.open(QIODevice::WriteOnly));
    QCOMPARE(file.write("%PDF-1.4\n"), qint64(9));
    file.close();

    Conversation chat;
    chat.files = {attachment(5, QStringLiteral("voice_00000002.file.m4a"), QString()),
                  attachment(4, QStringLiteral("song.mp3"), QString()),
                  attachment(3, QStringLiteral("voice_00000001.file.m4a"), QString()),
                  attachment(2, QStringLiteral("plan.pdf"), plan),
                  attachment(1, QStringLiteral("talk.flac"), QString())};
    QWidget host;
    host.resize(900, 700);
    AirDossier dossier(&host);
    dossier.setInfo(AirDossierInfo());
    dossier.attachments()->setSource(chat.read());
    host.show();
    host.activateWindow();
    QVERIFY(QTest::qWaitForWindowActive(&host));
    dossier.open();
    AirAttachmentsPanel* const panel = dossier.attachments();
    panel->openOnMedia();
    AirSegment* const tabs = tabsOf(*panel);
    QCOMPARE(tabs->choice(0)->text(), QStringLiteral("Photos and videos"));
    QCOMPARE(tabs->choice(1)->text(), QStringLiteral("Files"));
    QCOMPARE(tabs->choice(2)->text(), QStringLiteral("Voice messages"));
    QCOMPARE(tabs->choice(0)->isChecked(), true);

    QTest::keyClick(tabs->choice(0), Qt::Key_Right);
    QCOMPARE(panel->tab(), Tab::Files);
    QVERIFY(tabs->choice(1)->hasFocus());
    QVERIFY(tabs->choice(1)->isChecked());
    QCOMPARE(heardNames(*panel), (QStringList{QStringLiteral("song.mp3"),
                                              QStringLiteral("plan.pdf"),
                                              QStringLiteral("talk.flac")}));

    QTest::keyClick(tabs->choice(1), Qt::Key_Right);
    QCOMPARE(panel->tab(), Tab::Voice);
    // A voice message is said as one, not by the name of its file.
    QCOMPARE(heardNames(*panel), (QStringList{QStringLiteral("Voice message"),
                                              QStringLiteral("Voice message")}));
    // Past the last, the arrow stays.
    QTest::keyClick(tabs->choice(2), Qt::Key_Right);
    QCOMPARE(panel->tab(), Tab::Voice);
    QTest::keyClick(tabs->choice(2), Qt::Key_Left);
    QTest::keyClick(tabs->choice(1), Qt::Key_Left);
    QCOMPARE(panel->tab(), Tab::Media);
    QVERIFY(tabs->choice(0)->hasFocus());

    // Tab goes from the tabs to the first row of Files, past the tab after it.
    QTest::keyClick(tabs->choice(0), Qt::Key_Right);
    QTest::keyClick(tabs->choice(1), Qt::Key_Tab);
    QTest::keyClick(QApplication::focusWidget(), Qt::Key_Tab);
    QWidget* const first = rowsOf(*panel).value(0);
    QVERIFY(first != nullptr);
    QCOMPARE(QApplication::focusWidget(), first);
}

/** A tab with no files says so, in the words of iOS. */
void TestAirAttachmentsPanel::anEmptyTabSaysSo()
{
    Conversation chat;
    chat.files = {attachment(1, QStringLiteral("plan.pdf"), QString())};
    QWidget host;
    host.resize(900, 700);
    AirDossier dossier(&host);
    dossier.setInfo(AirDossierInfo());
    dossier.attachments()->setSource(chat.read());
    host.show();
    dossier.open();
    AirAttachmentsPanel* const panel = dossier.attachments();
    openOnFiles(panel);
    auto* const empty = panel->findChild<QLabel*>(QStringLiteral("attachmentsEmpty"));
    QVERIFY(empty != nullptr);
    QVERIFY(!empty->isVisibleTo(panel));

    panel->showTab(Tab::Voice);
    QVERIFY(empty->isVisibleTo(panel));
    QCOMPARE(empty->text(), QStringLiteral("Nothing here yet"));
    QVERIFY(rowsOf(*panel).isEmpty());

    // In Russian, as iOS says it.
    Translator::translate(QStringLiteral("ru"));
    QCOMPARE(empty->text(), QStringLiteral("Здесь пока пусто"));
    QCOMPARE(tabsOf(*panel)->choice(0)->text(), QStringLiteral("Фото и видео"));
    QCOMPARE(tabsOf(*panel)->choice(2)->text(), QStringLiteral("Голосовые"));
    Translator::translate(QStringLiteral("en"));
}

/**
 * A click or Enter on a file hands it to the chat, which opens it as the transcript does; "Show in
 * folder" opens the folder that holds it. Nothing opens the file itself straight away.
 */
void TestAirAttachmentsPanel::aFileOpensByClickAndEnterAndShowsItsFolder()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("plan.pdf"));
    QFile file(path);
    QVERIFY(file.open(QIODevice::WriteOnly));
    QCOMPARE(file.write("%PDF-1.4\n"), qint64(9));
    file.close();

    Conversation chat;
    chat.files = {attachment(1, QStringLiteral("plan.pdf"), path)};
    QWidget host;
    host.resize(900, 700);
    AirDossier dossier(&host);
    dossier.setInfo(AirDossierInfo());
    dossier.attachments()->setSource(chat.read());
    host.show();
    host.activateWindow();
    QVERIFY(QTest::qWaitForWindowActive(&host));
    dossier.open();
    AirAttachmentsPanel* const panel = dossier.attachments();
    openOnFiles(panel);
    QAbstractButton* const row = rowNamed(*panel, QStringLiteral("plan.pdf"));
    QVERIFY(row != nullptr);
    settle();
    QVERIFY(row->isEnabled());

    QSignalSpy opens(panel, &AirAttachmentsPanel::fileOpenRequested);
    QSignalSpy handed(&dossier, &AirDossier::fileOpenRequested);
    row->click();
    row->setFocus(Qt::TabFocusReason);
    QTest::keyClick(row, Qt::Key_Return);
    QCOMPARE(opens.count(), 2);
    QCOMPARE(opens.at(0).at(0).toString(), path);
    QCOMPARE(handed.count(), 2);
    QVERIFY(directOpens.urls.isEmpty());

    auto* const folder = row->findChild<AirButton*>(QStringLiteral("attachmentFolder"));
    QVERIFY(folder != nullptr);
    QVERIFY(folder->isVisibleTo(row));
    QCOMPARE(folder->text(), QStringLiteral("Show in folder"));
    QCOMPARE(folder->accessibleName(),
             QStringLiteral("Show %1 in folder").arg(Names::isolate(QStringLiteral("plan.pdf"))));
    // Enter on the button presses it, as on every button of the panel.
    folder->setFocus(Qt::TabFocusReason);
    QTest::keyClick(folder, Qt::Key_Return);
    QCOMPARE(directOpens.urls.size(), 1);
    QCOMPARE(QDir::cleanPath(directOpens.urls.at(0).toLocalFile()), QDir::cleanPath(dir.path()));
    QCOMPARE(opens.count(), 2);
}

/**
 * A file of theirs not whole yet, and one moved away, are listed but cannot be opened: the row
 * says why, in the words of iOS for the first, and offers no folder. KHANDAQ (MED-29, section 6
 * item 5): a click on either takes it to its message.
 */
void TestAirAttachmentsPanel::aFileThatIsNotHereSaysWhy()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    Conversation chat;
    chat.files = {
        attachment(2, QStringLiteral("moved.pdf"), dir.filePath(QStringLiteral("moved.pdf"))),
        attachment(1, QStringLiteral("incoming.pdf"), QString())};
    chat.files[1].transfer = Transfer::Offered;
    QWidget host;
    host.resize(900, 700);
    AirDossier dossier(&host);
    dossier.setInfo(AirDossierInfo());
    dossier.attachments()->setSource(chat.read());
    host.show();
    dossier.open();
    AirAttachmentsPanel* const panel = dossier.attachments();
    openOnFiles(panel);
    QSignalSpy opens(panel, &AirAttachmentsPanel::fileOpenRequested);
    MessageAsks asks(panel);

    QAbstractButton* const moved = rowNamed(*panel, QStringLiteral("moved.pdf"));
    QAbstractButton* const incoming = rowNamed(*panel, QStringLiteral("incoming.pdf"));
    QVERIFY(moved && incoming);
    QVERIFY(incoming->isEnabled());
    QVERIFY(incoming->accessibleName().endsWith(
        QStringLiteral(", This file has not been downloaded yet.")));
    QTRY_VERIFY(moved->accessibleName().endsWith(
        QStringLiteral(", This file is no longer on this computer.")));
    for (QAbstractButton* const row : {moved, incoming}) {
        QVERIFY(!row->findChild<AirButton*>(QStringLiteral("attachmentFolder"))->isVisibleTo(row));
        row->click();
    }
    QCOMPARE(opens.count(), 0);
    QVERIFY(directOpens.urls.isEmpty());
    QCOMPARE(asks.files.size(), 2);
    QCOMPARE(asks.files.at(0).name, QStringLiteral("moved.pdf"));
    QCOMPARE(asks.files.at(1).name, QStringLiteral("incoming.pdf"));
}

/**
 * Esc folds the panel back to the dossier, the focus on the button it was opened from. While it is
 * open, Tab reaches nothing of the dossier under it.
 */
void TestAirAttachmentsPanel::escFoldsItBackToTheDossierRow()
{
    Conversation chat;
    chat.files = {attachment(1, QStringLiteral("plan.pdf"), QString())};
    QWidget host;
    host.resize(900, 700);
    AirDossier dossier(&host);
    dossier.setInfo(AirDossierInfo());
    dossier.attachments()->setSource(chat.read());
    host.show();
    host.activateWindow();
    QVERIFY(QTest::qWaitForWindowActive(&host));
    dossier.open();
    auto* const button = dossier.findChild<AirButton*>(QStringLiteral("dossierAttachments"));
    auto* const block = dossier.findChild<AirButton*>(QStringLiteral("dossierBlock"));
    QVERIFY(button && block);
    button->setFocus(Qt::TabFocusReason);
    QTest::keyClick(button, Qt::Key_Space);
    AirAttachmentsPanel* const panel = dossier.attachments();
    QVERIFY(panel->isOpen());
    // Tab passes over the dossier under it.
    QVERIFY(!(block->focusPolicy() & Qt::TabFocus));
    QVERIFY(!(button->focusPolicy() & Qt::TabFocus));

    QTest::keyClick(QApplication::focusWidget(), Qt::Key_Escape);
    QVERIFY(!panel->isOpen());
    QVERIFY(dossier.isOpen());
    QVERIFY(button->hasFocus());
    QVERIFY(block->focusPolicy() & Qt::TabFocus);

    // The close button folds it too.
    button->click();
    QVERIFY(panel->isOpen());
    auto* const close = panel->findChild<AirIconButton*>(QStringLiteral("attachmentsClose"));
    QVERIFY(close != nullptr);
    QCOMPARE(close->accessibleName(), QStringLiteral("Close"));
    close->click();
    QVERIFY(!panel->isOpen());
    QVERIFY(dossier.isOpen());
}

/**
 * An open panel holds the focus it has: the window coming back to the front, or a click on the body
 * of the panel, gives the focus to the composer under it only when no panel holds it
 * (Widget::focusChatInput). Esc then still folds the panel.
 */
void TestAirAttachmentsPanel::anOpenPanelHoldsItsFocus()
{
    Conversation chat;
    chat.files = {attachment(1, QStringLiteral("plan.pdf"), QString())};
    QWidget host;
    host.resize(900, 700);
    auto* const outside = new AirButton(AirButton::Kind::Plain, &host);
    AirDossier dossier(&host);
    dossier.setInfo(AirDossierInfo());
    dossier.attachments()->setSource(chat.read());
    host.show();
    host.activateWindow();
    QVERIFY(QTest::qWaitForWindowActive(&host));
    QVERIFY(!AirFoldPanel::holdsFocus(nullptr));
    outside->setFocus(Qt::OtherFocusReason);
    QVERIFY(!AirFoldPanel::holdsFocus(host.focusWidget()));

    dossier.open();
    QVERIFY(AirFoldPanel::holdsFocus(host.focusWidget()));
    dossier.attachments()->openOnMedia();
    QWidget* const inPanel = host.focusWidget();
    QVERIFY(dossier.attachments()->isAncestorOf(inPanel));
    QVERIFY(AirFoldPanel::holdsFocus(inPanel));

    // Back in the dossier, the dossier holds it; folded, nothing does.
    dossier.attachments()->close();
    QVERIFY(AirFoldPanel::holdsFocus(host.focusWidget()));
    dossier.close();
    QVERIFY(!AirFoldPanel::holdsFocus(host.focusWidget()));
    QVERIFY(!AirFoldPanel::holdsFocus(inPanel));
}

/** The dossier folding, from its header or when the chat goes, folds the panel with it. */
void TestAirAttachmentsPanel::theDossierFoldsItAway()
{
    Conversation chat;
    QWidget host;
    host.resize(900, 700);
    auto* const outside = new AirButton(AirButton::Kind::Plain, &host);
    AirDossier dossier(&host);
    dossier.setInfo(AirDossierInfo());
    dossier.attachments()->setSource(chat.read());
    host.show();
    dossier.open();
    dossier.attachments()->openOnMedia();
    QVERIFY(dossier.attachments()->isOpen());
    QVERIFY(!(outside->focusPolicy() & Qt::TabFocus));
    dossier.close();
    QVERIFY(!dossier.attachments()->isOpen());
    QVERIFY(outside->focusPolicy() & Qt::TabFocus);
    for (AirButton* const button : dossier.findChildren<AirButton*>()) {
        if (!dossier.attachments()->isAncestorOf(button)) {
            QVERIFY2(button->focusPolicy() & Qt::TabFocus, qPrintable(button->objectName()));
        }
    }
}

/**
 * A file that comes while the panel is open stands on top of its tab once the changes settle,
 * without the panel opening again; the tab, the rows read and the focus stay. One that came whole
 * meanwhile can be opened.
 */
void TestAirAttachmentsPanel::aFileThatComesStandsOnTopWithoutOpeningItAgain()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString arrived = dir.filePath(QStringLiteral("arrived.pdf"));
    const QString plan = dir.filePath(QStringLiteral("plan.pdf"));
    for (const QString& path : {arrived, plan}) {
        QFile file(path);
        QVERIFY(file.open(QIODevice::WriteOnly));
        QCOMPARE(file.write("%PDF-1.4\n"), qint64(9));
    }

    Conversation chat;
    chat.files = {attachment(2, QStringLiteral("voice_0a1b2c3d.file.m4a"), QString()),
                  attachment(1, QStringLiteral("plan.pdf"), plan)};
    QWidget host;
    host.resize(900, 700);
    AirDossier dossier(&host);
    dossier.setInfo(AirDossierInfo());
    dossier.attachments()->setSource(chat.read());
    host.show();
    host.activateWindow();
    QVERIFY(QTest::qWaitForWindowActive(&host));
    dossier.open();
    AirAttachmentsPanel* const panel = dossier.attachments();
    openOnFiles(panel);
    QSignalSpy folds(panel, &AirFoldPanel::openChanged);
    QWidget* const planRow = rowsOf(*panel).value(0);
    QVERIFY(planRow != nullptr);
    planRow->setFocus(Qt::TabFocusReason);

    // It is coming: no path yet.
    chat.files.prepend(attachment(3, QStringLiteral("arrived.pdf"), QString()));
    chat.files[0].transfer = Transfer::Moving;
    panel->filesChanged();
    // Another change at once is read with it.
    panel->filesChanged();
    QTRY_COMPARE(heardNames(*panel),
                 (QStringList{QStringLiteral("arrived.pdf"), QStringLiteral("plan.pdf")}));
    QCOMPARE(folds.count(), 0);
    QVERIFY(panel->isOpen());
    QCOMPARE(panel->tab(), Tab::Files);
    QVERIFY(planRow->hasFocus());
    QVERIFY(!showsFolder(rowNamed(*panel, QStringLiteral("arrived.pdf"))));

    // It came whole.
    chat.files[0].path = arrived;
    chat.files[0].transfer = Transfer::Done;
    panel->filesChanged();
    QTRY_VERIFY(rowNamed(*panel, QStringLiteral("arrived.pdf"))
                && showsFolder(rowNamed(*panel, QStringLiteral("arrived.pdf"))));
    QCOMPARE(rowsOf(*panel).size(), 2);
    QSignalSpy opens(panel, &AirAttachmentsPanel::fileOpenRequested);
    rowNamed(*panel, QStringLiteral("arrived.pdf"))->click();
    QCOMPARE(opens.count(), 1);

    // One deleted from the conversation goes; the focus it held stays in the list.
    rowNamed(*panel, QStringLiteral("plan.pdf"))->setFocus(Qt::TabFocusReason);
    chat.files.removeLast();
    panel->filesChanged();
    QTRY_COMPARE(heardNames(*panel), QStringList{QStringLiteral("arrived.pdf")});
    QVERIFY(rowNamed(*panel, QStringLiteral("arrived.pdf"))->hasFocus());
    QCOMPARE(folds.count(), 0);

    // Folded, it reads nothing as the conversation changes.
    panel->close();
    const int reads = chat.reads;
    panel->filesChanged();
    QTest::qWait(AirAttachmentsPanel::settleMs * 2);
    QCOMPARE(chat.reads, reads);
}

/**
 * A page at a time: the list reads on as it is scrolled to its end, and stops at the first file.
 */
void TestAirAttachmentsPanel::theListReadsOnAtItsEnd()
{
    Conversation chat;
    for (int order = 450; order >= 1; --order) {
        chat.files.append(attachment(order, QStringLiteral("file %1.pdf").arg(order), QString()));
    }
    QWidget host;
    host.resize(900, 700);
    AirDossier dossier(&host);
    dossier.setInfo(AirDossierInfo());
    dossier.attachments()->setSource(chat.read());
    host.show();
    dossier.open();
    AirAttachmentsPanel* const panel = dossier.attachments();
    openOnFiles(panel);
    settle();
    QCOMPARE(rowsOf(*panel).size(), Air::AttachmentList::pageSize);
    QCOMPARE(heardName(rowsOf(*panel).first()), QStringLiteral("file 450.pdf"));

    QScrollBar* const bar = panel->findChild<QScrollArea*>()->verticalScrollBar();
    QTRY_VERIFY(bar->maximum() > 0);
    // Short of the end nothing more is read.
    bar->setValue(bar->maximum() / 2);
    settle();
    QCOMPARE(rowsOf(*panel).size(), Air::AttachmentList::pageSize);
    const int firstEnd = bar->maximum();
    bar->setValue(firstEnd);
    QTRY_COMPARE(rowsOf(*panel).size(), 2 * Air::AttachmentList::pageSize);
    // Every end after it reads one page more, up to the first file.
    int end = firstEnd;
    for (int read = 2 * Air::AttachmentList::pageSize; read < chat.files.size();) {
        QTRY_VERIFY(bar->maximum() > end);
        end = bar->maximum();
        bar->setValue(end);
        read = std::min(read + Air::AttachmentList::pageSize, chat.files.size());
        QTRY_COMPARE(rowsOf(*panel).size(), read);
    }
    QCOMPARE(heardName(rowsOf(*panel).last()), QStringLiteral("file 1.pdf"));
}

/**
 * The line under a file is its size and when it came, as iOS writes it, in the digits and the
 * words of the language (CNT-10), the year only when it is not this one.
 */
void TestAirAttachmentsPanel::theLineUnderAFileIsInTheDigitsOfTheLanguage()
{
    const QDateTime now(QDate(2026, 12, 2), QTime(16, 0));
    const qint64 at = novemberAfternoon();
    QCOMPARE(AirStrings::attachmentMetaText(1250000, at, now, QLocale(QStringLiteral("en")),
                                            false),
             QStringLiteral("1.3 MB, Nov 12 at 15:32"));
    QCOMPARE(AirStrings::attachmentMetaText(1250000, at, now.addYears(1),
                                            QLocale(QStringLiteral("en")), false),
             QStringLiteral("1.3 MB, Nov 12, 2026 at 15:32"));
    // KHANDAQ (parity MSG-31): on a system of 12 hours, as a bubble writes it.
    QCOMPARE(AirStrings::attachmentMetaText(1250000, at, now, QLocale(QStringLiteral("en")), true),
             QStringLiteral("1.3 MB, Nov 12 at 3:32 PM"));

    Translator::translate(QStringLiteral("ar"));
    const QString arabic =
        AirStrings::attachmentMetaText(1250000, at, now, QLocale(QStringLiteral("ar")), false);
    for (const QChar digit : arabic) {
        QVERIFY2(digit < QLatin1Char('0') || digit > QLatin1Char('9'), qPrintable(arabic));
    }
    QVERIFY2(arabic.contains(QStringLiteral("١٥:٣٢")), qPrintable(arabic));
    QVERIFY2(arabic.contains(QStringLiteral("في")), qPrintable(arabic));

    // And so it stands under a file of the panel.
    Conversation chat;
    chat.files = {attachment(0, QStringLiteral("plan.pdf"), QString(), 1250000)};
    QWidget host;
    host.resize(900, 700);
    AirDossier dossier(&host);
    dossier.setInfo(AirDossierInfo());
    dossier.attachments()->setSource(chat.read());
    host.show();
    dossier.open();
    openOnFiles(dossier.attachments());
    QAbstractButton* const row = rowNamed(*dossier.attachments(), QStringLiteral("plan.pdf"));
    QVERIFY(row != nullptr);
    const QString spoken = row->accessibleName();
    QVERIFY2(spoken.contains(QStringLiteral("١٫٣")), qPrintable(spoken));
    QVERIFY2(spoken.contains(QStringLiteral("١٥:٣٢")), qPrintable(spoken));
    QCOMPARE(tabsOf(*dossier.attachments())->choice(1)->text(), QStringLiteral("الملفات"));
    Translator::translate(QStringLiteral("en"));
    // The rows say the new language at once.
    const QString english =
        rowNamed(*dossier.attachments(), QStringLiteral("plan.pdf"))->accessibleName();
    QVERIFY2(english.contains(QStringLiteral("15:32")), qPrintable(english));
}

/**
 * A name that turns the words around it (an RLO, an Arabic name) is isolated in what is said, and
 * a file name keeps no control of direction (NAMES.md §6.2, §8).
 */
void TestAirAttachmentsPanel::aNameIsIsolatedInWhatIsSaid()
{
    const QString tricky = QStringLiteral("invoice‮fdp.exe");
    const QString arabic = QStringLiteral("تقرير.pdf");
    Conversation chat;
    chat.files = {attachment(2, tricky, QStringLiteral("/nowhere/x.exe")),
                  attachment(1, arabic, QStringLiteral("/nowhere/y.pdf"))};
    QWidget host;
    host.resize(900, 700);
    AirDossier dossier(&host);
    dossier.setInfo(AirDossierInfo());
    dossier.attachments()->setSource(chat.read());
    host.show();
    dossier.open();
    AirAttachmentsPanel* const panel = dossier.attachments();
    openOnFiles(panel);
    const QList<QWidget*> rows = rowsOf(*panel);
    QCOMPARE(rows.size(), 2);
    const QString shownTricky = Names::sanitizeDisplayText(tricky);
    QVERIFY(!shownTricky.contains(QChar(0x202E)));
    QVERIFY(rows.at(0)->accessibleName().startsWith(Names::isolate(shownTricky)
                                                    + QStringLiteral(", ")));
    QVERIFY(rows.at(1)->accessibleName().startsWith(Names::isolate(arabic) + QStringLiteral(", ")));
    QVERIFY(!rows.at(0)->accessibleName().contains(QChar(0x202E)));
    const auto* const folder =
        rows.at(1)->findChild<AirButton*>(QStringLiteral("attachmentFolder"));
    QCOMPARE(folder->accessibleName(), QStringLiteral("Show ⁨تقرير.pdf⁩ in folder"));
}

/** In Arabic the row is mirrored: the glyph at the right, "Show in folder" at the left. */
void TestAirAttachmentsPanel::rightToLeftTheRowIsMirrored()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("plan.pdf"));
    QFile file(path);
    QVERIFY(file.open(QIODevice::WriteOnly));
    QCOMPARE(file.write("%PDF-1.4\n"), qint64(9));
    file.close();
    Conversation chat;
    chat.files = {attachment(1, QStringLiteral("plan.pdf"), path)};
    QWidget host;
    host.setLayoutDirection(Qt::RightToLeft);
    host.resize(900, 700);
    AirDossier dossier(&host);
    dossier.setInfo(AirDossierInfo());
    dossier.attachments()->setSource(chat.read());
    host.show();
    dossier.open();
    AirAttachmentsPanel* const panel = dossier.attachments();
    openOnFiles(panel);
    settle();
    QWidget* const row = rowsOf(*panel).value(0);
    QVERIFY(row != nullptr);
    QCOMPARE(row->layoutDirection(), Qt::RightToLeft);
    QVERIFY(row->isEnabled());
    const auto* const folder = row->findChild<AirButton*>(QStringLiteral("attachmentFolder"));
    QVERIFY(folder != nullptr);
    QVERIFY(folder->isVisibleTo(row));
    QVERIFY(folder->geometry().right() < row->width() / 2);
    const AirSegment* const tabs = tabsOf(*panel);
    QVERIFY(tabs->choice(0)->geometry().left() > tabs->choice(2)->geometry().left());
    // The arrow to the left goes on to Files, the way the tabs stand.
    panel->showTab(Tab::Media);
    tabs->choice(0)->setFocus(Qt::TabFocusReason);
    QTest::keyClick(tabs->choice(0), Qt::Key_Left);
    QCOMPARE(panel->tab(), Tab::Files);
}

/**
 * KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 4): the items stand under their days, the newest
 * day first and the newest item first in each, every day marked as the conversation marks it.
 */
void TestAirAttachmentsPanel::theItemsStandUnderTheirDaysNewestFirst()
{
    const QDate today = QDate::currentDate();
    const QDate yesterday = today.addDays(-1);
    const QDate older(2026, 11, 12);
    const auto onDay = [](qint64 order, const QString& name, const QDate& day, const QTime& time) {
        Air::Attachment file = attachment(order, name, QString());
        file.timeMs = QDateTime(day, time).toMSecsSinceEpoch();
        return file;
    };
    Conversation chat;
    chat.files = {onDay(4, QStringLiteral("late.pdf"), today, QTime(0, 0, 20)),
                  onDay(3, QStringLiteral("early.pdf"), today, QTime(0, 0, 10)),
                  onDay(2, QStringLiteral("before.pdf"), yesterday, QTime(12, 0)),
                  onDay(1, QStringLiteral("old.pdf"), older, QTime(15, 32))};
    QWidget host;
    host.resize(900, 700);
    AirDossier dossier(&host);
    dossier.setInfo(AirDossierInfo());
    dossier.attachments()->setSource(chat.read());
    host.show();
    dossier.open();
    AirAttachmentsPanel* const panel = dossier.attachments();
    openOnFiles(panel);
    const QLocale locale = Translator::locale();
    const auto mark = [&today, &locale](const QDate& day) {
        return QStringLiteral("day ") + AirStrings::dayMarkText(day, today, locale);
    };
    QCOMPARE(standing(*panel),
             (QStringList{mark(today), QStringLiteral("late.pdf"), QStringLiteral("early.pdf"),
                          mark(yesterday), QStringLiteral("before.pdf"), mark(older),
                          QStringLiteral("old.pdf")}));
    // An item says its day too; a mark takes no Tab.
    QAbstractButton* const before = rowNamed(*panel, QStringLiteral("before.pdf"));
    QVERIFY(before != nullptr);
    QVERIFY(before->accessibleName().contains(AirStrings::dayMarkText(yesterday, today, locale)));
    for (QLabel* const label : panel->findChildren<QLabel*>(QStringLiteral("attachmentsDay"))) {
        QVERIFY(!(label->focusPolicy() & Qt::TabFocus));
    }
}

/**
 * KHANDAQ (MED-29, section 5): the photos and videos of the newest day stand as the mosaic of the
 * phones, its big tile the newest; those of another day three to a row; all of them three apart.
 * In a language written from the right it is mirrored.
 */
void TestAirAttachmentsPanel::theNewestDayIsTheMosaicAndTheOthersTheGrid()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    ReaderReset reset;
    // A picture for each, and a length that says which it is: 10 s more than its order.
    AirAttachmentsPanel::setPictureReader(
        [](const QString& path, Air::ChatGallery::Kind, int side) {
            AirAttachmentsPanel::Picture picture;
            picture.image = QImage(side, side, QImage::Format_RGB32);
            picture.image.fill(Qt::darkGreen);
            picture.lengthMs = (10 + QFileInfo(path).completeBaseName().mid(4).toInt()) * 1000;
            return picture;
        });
    const QDate today = QDate::currentDate();
    Conversation chat;
    for (int order = 7; order >= 1; --order) {
        const QString name = QStringLiteral("clip%1.mp4").arg(order);
        QVERIFY(written(dir.filePath(name)));
        Air::Attachment file = attachment(order, name, dir.filePath(name));
        const QDateTime time = order >= 3 ? QDateTime(today, QTime(0, 0, order))
                                          : QDateTime(QDate(2026, 11, 12), QTime(15, order));
        file.timeMs = time.toMSecsSinceEpoch();
        chat.files.append(file);
    }
    for (const Qt::LayoutDirection direction : {Qt::LeftToRight, Qt::RightToLeft}) {
        QWidget host;
        host.setLayoutDirection(direction);
        host.resize(900, 700);
        AirDossier dossier(&host);
        dossier.setInfo(AirDossierInfo());
        dossier.attachments()->setSource(chat.read());
        host.show();
        dossier.open();
        AirAttachmentsPanel* const panel = dossier.attachments();
        panel->openOnMedia();
        settle();
        QList<QWidget*> blocks;
        const auto* const holder = panel->findChild<QWidget*>(QStringLiteral("attachmentsRows"));
        QVERIFY(holder && holder->layout());
        for (int index = 0; index < holder->layout()->count(); ++index) {
            QWidget* const block = holder->layout()->itemAt(index)->widget();
            if (block && block->objectName() == QLatin1String("attachmentsBlock")) {
                blocks.append(block);
            }
        }
        QCOMPARE(blocks.size(), 2);
        QCOMPARE(blocks.at(0)->layoutDirection(), direction);
        QTRY_VERIFY(blocks.at(0)->width() > 0);
        const int gap = AirAttachmentsPanel::tileGap;
        const int cell = (blocks.at(0)->width() - 2 * gap) / 3;
        const int two = 2 * cell + gap;
        const QRect big(0, 0, two, two);
        QCOMPARE(tilePlaces(blocks.at(0)),
                 wantedPlaces(blocks.at(0), {big, QRect(2 * (cell + gap), 0, cell, cell),
                                             QRect(2 * (cell + gap), cell + gap, cell, cell),
                                             QRect(0, 2 * (cell + gap), cell, cell),
                                             QRect(cell + gap, 2 * (cell + gap), two, cell)}));
        QCOMPARE(tilePlaces(blocks.at(1)),
                 wantedPlaces(blocks.at(1), {QRect(0, 0, cell, cell),
                                             QRect(cell + gap, 0, cell, cell)}));
        QVERIFY(blocks.at(0)->height() >= 3 * cell + 2 * gap);
        // The big tile is the newest: its length says so once its file is read.
        const QRect bigShown = QStyle::visualRect(direction, blocks.at(0)->rect(), big);
        QWidget* newest = nullptr;
        for (QWidget* const tile : tilesOf(blocks.at(0))) {
            if (tile->geometry() == bigShown) {
                newest = tile;
            }
        }
        QVERIFY(newest != nullptr);
        QTRY_VERIFY2(newest->accessibleName().contains(AirStrings::durationText(17)),
                     qPrintable(newest->accessibleName()));
    }
}

/**
 * KHANDAQ (MED-29, section 5): a tile is said by its kind, its length, its day and its time; a
 * picture a new member got as a preview says so; a photo has no length.
 */
void TestAirAttachmentsPanel::aTileSaysItsKindLengthDayAndPreview()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    ReaderReset reset;
    AirAttachmentsPanel::setPictureReader(
        [](const QString&, Air::ChatGallery::Kind kind, int side) {
            AirAttachmentsPanel::Picture picture;
            picture.image = QImage(side, side, QImage::Format_RGB32);
            picture.image.fill(Qt::darkGreen);
            picture.lengthMs = kind == Air::ChatGallery::Kind::Video ? 75000 : -1;
            return picture;
        });
    const QString clip = dir.filePath(QStringLiteral("clip.mp4"));
    const QString photo = dir.filePath(QStringLiteral("photo.jpg"));
    QVERIFY(written(clip) && written(photo));
    Conversation chat;
    chat.files = {attachment(2, QStringLiteral("clip.mp4"), clip),
                  attachment(1, QStringLiteral("photo.jpg"), photo)};
    chat.files[1].fileId = QByteArray(32, '\x31');
    QWidget host;
    host.resize(900, 700);
    AirDossier dossier(&host);
    dossier.setInfo(AirDossierInfo());
    dossier.attachments()->setSource(chat.read());
    dossier.attachments()->setPreviewFiles(
        [](const QByteArray& fileId) { return fileId == QByteArray(32, '\x31'); });
    host.show();
    dossier.open();
    AirAttachmentsPanel* const panel = dossier.attachments();
    panel->openOnMedia();
    settle();
    const QList<QWidget*> tiles = rowsOf(*panel);
    QCOMPARE(tiles.size(), 2);
    const QString day =
        AirStrings::dayMarkText(QDate(2026, 11, 12), QDate::currentDate(), Translator::locale());
    QTRY_VERIFY2(tiles.at(0)->accessibleName().contains(AirStrings::durationText(75)),
                 qPrintable(tiles.at(0)->accessibleName()));
    const QString video = tiles.at(0)->accessibleName();
    QVERIFY2(video.startsWith(QStringLiteral("Video, ")), qPrintable(video));
    QVERIFY2(video.contains(day), qPrintable(video));
    QVERIFY2(!video.contains(AirStrings::text(Text::HistoryPreviewOnly)), qPrintable(video));
    const QString picture = tiles.at(1)->accessibleName();
    QVERIFY2(picture.startsWith(QStringLiteral("Photo, ")), qPrintable(picture));
    QVERIFY2(picture.endsWith(QStringLiteral(", ") + AirStrings::text(Text::HistoryPreviewOnly)),
             qPrintable(picture));
    QVERIFY2(!picture.contains(AirStrings::durationText(75)), qPrintable(picture));
}

/**
 * KHANDAQ (MED-29, sections 5 and 6 item 5): a photo or a video that is not here says what keeps
 * it, as its entry does: not downloaded, on its way with what is left, stopped, or waiting for its
 * Show. A click takes it to its message, and no viewer opens.
 */
void TestAirAttachmentsPanel::anItemThatIsNotHereSaysItsStateAndGoesToItsMessage()
{
    Conversation chat;
    chat.files = {attachment(4, QStringLiteral("offered.mp4"), QString()),
                  attachment(3, QStringLiteral("coming.mp4"), QString()),
                  attachment(2, QStringLiteral("stopped.mp4"), QString()),
                  attachment(1, QStringLiteral("held.jpg"), QStringLiteral("/nowhere/held.jpg"))};
    chat.files[0].transfer = Transfer::Offered;
    chat.files[1].transfer = Transfer::Moving;
    chat.files[1].moved = 1000; // 200 B left, not the whole 1 KB (1000 B reads 1 KB too)
    chat.files[2].transfer = Transfer::Stopped;
    chat.files[3].held = true;
    QWidget host;
    host.resize(900, 700);
    AirDossier dossier(&host);
    dossier.setInfo(AirDossierInfo());
    dossier.attachments()->setSource(chat.read());
    host.show();
    dossier.open();
    AirAttachmentsPanel* const panel = dossier.attachments();
    MessageAsks asks(panel);
    panel->openOnMedia();
    settle();
    const QList<QWidget*> tiles = rowsOf(*panel);
    QCOMPARE(tiles.size(), 4);
    const QLocale locale = Translator::locale();
    const QStringList states{
        AirStrings::text(Text::AttachmentsNotDownloaded),
        AirStrings::text(Text::FileLeft).arg(AirStrings::byteSizeText(200, locale)),
        AirStrings::text(Text::FileDownloadStopped), AirStrings::text(Text::FileWaitsTap)};
    for (int index = 0; index < tiles.size(); ++index) {
        const QString said = tiles.at(index)->accessibleName();
        QVERIFY2(said.contains(states.at(index)), qPrintable(said));
        auto* const tile = qobject_cast<QAbstractButton*>(tiles.at(index));
        QVERIFY(tile != nullptr);
        tile->click();
    }
    QCOMPARE(asks.files.size(), 4);
    QCOMPARE(asks.files.at(0).name, QStringLiteral("offered.mp4"));
    QCOMPARE(asks.files.at(3).name, QStringLiteral("held.jpg"));
    QVERIFY(!openViewer());
}

/**
 * KHANDAQ (MED-29, sections 5 and 6 item 4): in a group a voice message and a circle name the
 * member who sent them; a circle says its length from its tag, and a click takes it to its
 * message, here or not.
 */
void TestAirAttachmentsPanel::aCircleGoesToItsMessageAndAVoiceMessageNamesItsMember()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    ReaderReset reset;
    AirAttachmentsPanel::setPictureReader([](const QString&, Air::ChatGallery::Kind, int side) {
        AirAttachmentsPanel::Picture picture;
        picture.image = QImage(side, side, QImage::Format_RGB32);
        picture.image.fill(Qt::darkGreen);
        return picture;
    });
    const QString circlePath = dir.filePath(QStringLiteral("circle_0a1b2c3d.mp4"));
    QVERIFY(written(circlePath));
    Air::Attachment circle = attachment(2, QStringLiteral("circle_0a1b2c3d.mp4"), circlePath,
                                       4000);
    circle.fileId = Air::VideoMessage::writeTag(12000, 480, QByteArray(20, '\x5a'));
    QVERIFY(!circle.fileId.isEmpty());
    circle.authorName = QStringLiteral("member");
    Air::Attachment voice = attachment(1, QStringLiteral("voice_0a1b2c3d.file.m4a"), QString());
    voice.transfer = Transfer::Offered;
    voice.authorName = QStringLiteral("member");
    Conversation chat;
    chat.files = {circle, voice};
    QWidget host;
    host.resize(900, 700);
    auto* const dossier = new AirGroupDossier(&host);
    dossier->setInfo(AirGroupInfo());
    dossier->attachments()->setSource(chat.read(), true);
    host.show();
    dossier->open();
    AirAttachmentsPanel* const panel = dossier->attachments();
    MessageAsks asks(panel);
    panel->openOnMedia();
    panel->showTab(Tab::Voice);
    const QList<QWidget*> rows = rowsOf(*panel);
    QCOMPARE(rows.size(), 2);
    const QString member = Names::isolate(QStringLiteral("member"));
    QCOMPARE(rows.at(0)->objectName(), QStringLiteral("attachmentCircle"));
    const QString circleSaid = rows.at(0)->accessibleName();
    QVERIFY2(circleSaid.startsWith(QStringLiteral("Video message, ")), qPrintable(circleSaid));
    QVERIFY2(circleSaid.contains(AirStrings::durationText(12)), qPrintable(circleSaid));
    QVERIFY2(circleSaid.endsWith(member), qPrintable(circleSaid));
    QCOMPARE(rows.at(1)->objectName(), QStringLiteral("attachmentVoice"));
    const QString voiceSaid = rows.at(1)->accessibleName();
    QVERIFY2(voiceSaid.startsWith(QStringLiteral("Voice message, ")
                                   + AirStrings::text(Text::AttachmentsNotDownloaded)),
             qPrintable(voiceSaid));
    QVERIFY2(voiceSaid.endsWith(member), qPrintable(voiceSaid));
    for (QWidget* const row : rows) {
        auto* const button = qobject_cast<QAbstractButton*>(row);
        QVERIFY(button != nullptr);
        button->click();
    }
    QCOMPARE(asks.files.size(), 2);
    QCOMPARE(asks.files.at(0).name, QStringLiteral("circle_0a1b2c3d.mp4"));
    QVERIFY(!openViewer());
}

/**
 * KHANDAQ (MED-29, section 6 item 1): a photo opens the viewer over the photos and videos of the
 * tab that are here, in the order of the gallery. An item of an album says its place among those
 * of its album that are here, "2 of 2", with the album's caption; one alone says neither.
 */
void TestAirAttachmentsPanel::aPhotoOpensTheViewerOverThePicturesThatAreHere()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const auto picture = [&dir](const QString& name) {
        const QString path = dir.filePath(name);
        QImage image(16, 12, QImage::Format_RGB32);
        image.fill(Qt::darkGreen);
        return image.save(path, "PNG") ? path : QString();
    };
    Air::Album::Tag tag;
    tag.albumId = QByteArray(8, '\x21');
    tag.count = 3;
    tag.hasCaption = true;
    const auto albumItem = [&tag](int index) {
        Air::Album::Tag item = tag;
        item.index = index;
        return Air::Album::makeTag(item, QByteArray(16, '\x02'));
    };
    Conversation chat;
    const QString alone = picture(QStringLiteral("alone.png"));
    const QString first = picture(QStringLiteral("first.png"));
    const QString second = picture(QStringLiteral("second.png"));
    QVERIFY(!alone.isEmpty() && !first.isEmpty() && !second.isEmpty());
    chat.files = {attachment(4, QStringLiteral("alone.png"), alone),
                  attachment(3, QStringLiteral("second.png"), second),
                  attachment(2, QStringLiteral("first.png"), first),
                  attachment(1, QStringLiteral("third.png"), QString())};
    chat.files[1].fileId = albumItem(1);
    chat.files[2].fileId = albumItem(0);
    chat.files[3].fileId = albumItem(2);
    chat.files[3].transfer = Transfer::Offered;
    QWidget host;
    host.resize(900, 700);
    AirDossier dossier(&host);
    dossier.setInfo(AirDossierInfo());
    dossier.attachments()->setSource(chat.read());
    dossier.attachments()->setCaptionOf([](const Air::Attachment& file) {
        return Air::Album::readTag(file.fileId, Air::Album::Where::File)
                   ? QStringLiteral("Words under the album")
                   : QString();
    });
    host.show();
    dossier.open();
    AirAttachmentsPanel* const panel = dossier.attachments();
    panel->openOnMedia();
    settle();
    // The album stands together where its earliest item stands, its items in their order.
    QCOMPARE(standing(*panel).mid(1), (QStringList{QStringLiteral("Photo"), QStringLiteral("Photo"),
                                                   QStringLiteral("Photo"),
                                                   QStringLiteral("Photo")}));
    const QList<QWidget*> tiles = rowsOf(*panel);
    QCOMPARE(tiles.size(), 4);
    auto* const secondTile = qobject_cast<QAbstractButton*>(tiles.at(2));
    QVERIFY(secondTile != nullptr);
    secondTile->click();
    ImageViewerWidget* const viewer = openViewer();
    QVERIFY(viewer != nullptr);
    QCOMPARE(viewer->shownPath(), second);
    QCOMPARE(viewer->shownCount(), QStringLiteral("2 of 2"));
    QCOMPARE(viewer->shownWords(), QStringLiteral("Words under the album"));
    QTest::keyClick(viewer, Qt::Key_Left);
    QCOMPARE(viewer->shownPath(), first);
    QCOMPARE(viewer->shownCount(), QStringLiteral("1 of 2"));
    QTest::keyClick(viewer, Qt::Key_Left);
    QCOMPARE(viewer->shownPath(), alone);
    QCOMPARE(viewer->shownCount(), QString());
    QCOMPARE(viewer->shownWords(), QString());
    // The first of the gallery is the first of the viewer.
    QTest::keyClick(viewer, Qt::Key_Left);
    QCOMPARE(viewer->shownPath(), alone);
    // The one not here is not in it: past the album there is nothing more.
    QTest::keyClick(viewer, Qt::Key_Right);
    QTest::keyClick(viewer, Qt::Key_Right);
    QTest::keyClick(viewer, Qt::Key_Right);
    QCOMPARE(viewer->shownPath(), second);
    viewer->close();
}

/**
 * KHANDAQ (MED-29, section 6 item 6): the menu of a tile, of a file and of a voice message holds
 * Show in chat, which asks for the item's message.
 */
void TestAirAttachmentsPanel::showInChatIsTheMenuOfEveryItem()
{
    Conversation chat;
    chat.files = {attachment(3, QStringLiteral("voice_0a1b2c3d.file.m4a"), QString()),
                  attachment(2, QStringLiteral("photo.jpg"), QString()),
                  attachment(1, QStringLiteral("plan.pdf"), QString())};
    QWidget host;
    host.resize(900, 700);
    AirDossier dossier(&host);
    dossier.setInfo(AirDossierInfo());
    dossier.attachments()->setSource(chat.read());
    host.show();
    host.activateWindow();
    QVERIFY(QTest::qWaitForWindowActive(&host));
    dossier.open();
    AirAttachmentsPanel* const panel = dossier.attachments();
    MessageAsks asks(panel);
    const QString words = QStringLiteral("Show in chat");
    for (const Tab tab : {Tab::Media, Tab::Files, Tab::Voice}) {
        if (tab == Tab::Media) {
            panel->openOnMedia();
        } else {
            panel->showTab(tab);
        }
        settle();
        QWidget* const item = rowsOf(*panel).value(0);
        QVERIFY(item != nullptr);
        QCOMPARE(menuOf(item, words), QStringList{words});
    }
    QCOMPARE(asks.files.size(), 3);
    QCOMPARE(asks.files.at(0).name, QStringLiteral("photo.jpg"));
    QCOMPARE(asks.files.at(1).name, QStringLiteral("plan.pdf"));
    QCOMPARE(asks.files.at(2).name, QStringLiteral("voice_0a1b2c3d.file.m4a"));
}

/**
 * KHANDAQ (MED-29, section 2): an item goes at the end its auto-delete set, as its entry does,
 * without the store being read again; one past its end is not shown.
 */
void TestAirAttachmentsPanel::anItemGoesAtTheEndItsAutoDeleteSet()
{
    Conversation chat;
    chat.files = {attachment(3, QStringLiteral("soon.pdf"), QString()),
                  attachment(2, QStringLiteral("past.pdf"), QString()),
                  attachment(1, QStringLiteral("stays.pdf"), QString())};
    chat.files[0].fileId = QByteArray(32, '\x41');
    chat.files[1].fileId = QByteArray(32, '\x42');
    chat.files[2].fileId = QByteArray(32, '\x43');
    const qint64 now = QDateTime::currentMSecsSinceEpoch();
    QHash<QByteArray, qint64> ends;
    ends.insert(QByteArray(32, '\x41'), now + 1500);
    ends.insert(QByteArray(32, '\x42'), now - 1000);
    QWidget host;
    host.resize(900, 700);
    AirDossier dossier(&host);
    dossier.setInfo(AirDossierInfo());
    dossier.attachments()->setSource(chat.read());
    dossier.attachments()->setEndOf(
        [ends](const QByteArray& fileId) { return ends.value(fileId); });
    host.show();
    dossier.open();
    AirAttachmentsPanel* const panel = dossier.attachments();
    openOnFiles(panel);
    settle();
    QCOMPARE(heardNames(*panel),
             (QStringList{QStringLiteral("soon.pdf"), QStringLiteral("stays.pdf")}));
    const int reads = chat.reads;
    QTRY_COMPARE(heardNames(*panel), QStringList{QStringLiteral("stays.pdf")});
    QVERIFY(QDateTime::currentMSecsSinceEpoch() >= now + 1500);
    QCOMPARE(chat.reads, reads);
}

/**
 * KHANDAQ (MED-29, section 3): a read of the store that fails says so in place of the tab, with
 * Retry, which reads the tab again.
 */
void TestAirAttachmentsPanel::aReadThatFailsSaysSoWithRetry()
{
    Conversation chat;
    chat.files = {attachment(1, QStringLiteral("plan.pdf"), QString())};
    chat.broken = true;
    QWidget host;
    host.resize(900, 700);
    AirDossier dossier(&host);
    dossier.setInfo(AirDossierInfo());
    dossier.attachments()->setSource(chat.read());
    host.show();
    dossier.open();
    AirAttachmentsPanel* const panel = dossier.attachments();
    openOnFiles(panel);
    auto* const failure = panel->findChild<QWidget*>(QStringLiteral("attachmentsFailed"));
    auto* const said = panel->findChild<QLabel*>(QStringLiteral("attachmentsFailedText"));
    auto* const retry = panel->findChild<AirButton*>(QStringLiteral("attachmentsRetry"));
    auto* const empty = panel->findChild<QLabel*>(QStringLiteral("attachmentsEmpty"));
    QVERIFY(failure && said && retry && empty);
    QVERIFY(failure->isVisibleTo(panel));
    QVERIFY(!empty->isVisibleTo(panel));
    QVERIFY(rowsOf(*panel).isEmpty());
    QCOMPARE(said->text(), QStringLiteral("The attachments could not be read."));
    QCOMPARE(retry->text(), QStringLiteral("Retry"));

    chat.broken = false;
    retry->click();
    QVERIFY(!failure->isVisibleTo(panel));
    QCOMPARE(panel->tab(), Tab::Files);
    QCOMPARE(heardNames(*panel), QStringList{QStringLiteral("plan.pdf")});
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    TestAirAttachmentsPanel test;
    return QTest::qExec(&test, argc, argv);
}

#include "airattachmentspanel_test.moc"
