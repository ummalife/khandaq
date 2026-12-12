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
#include "src/model/air/airattachments.h"
#include "src/model/names/namerules.h"
#include "src/widget/air/airdossier.h"
#include "src/widget/air/airgroupdossier.h"
#include "src/widget/air/airmediaparts.h"
#include "src/widget/air/airpanels.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/translator.h"

#include <QApplication>
#include <QDateTime>
#include <QDesktopServices>
#include <QDir>
#include <QFile>
#include <QLabel>
#include <QLayout>
#include <QScrollArea>
#include <QScrollBar>
#include <QSignalSpy>
#include <QTemporaryDir>
#include <QUrl>
#include <QtTest/QtTest>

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
 * others came last. reads counts how often it was asked.
 */
struct Conversation
{
    QVector<Air::Attachment> files;
    int reads = 0;

    Air::AttachmentList::Read read()
    {
        return [this](const Air::AttachmentPlace& place, int count) {
            ++reads;
            QVector<Air::Attachment> page;
            for (const Air::Attachment& file : files) {
                if (page.size() < count && Air::standsBefore(file, place, false)) {
                    page.append(file);
                }
            }
            return page;
        };
    }
};

/** The rows of the tab in the order they stand, top to bottom. */
QList<QWidget*> rowsOf(const AirAttachmentsPanel& panel)
{
    QList<QWidget*> rows;
    const auto* const holder = panel.findChild<QWidget*>(QStringLiteral("attachmentsRows"));
    if (!holder || !holder->layout()) {
        return rows;
    }
    for (int index = 0; index < holder->layout()->count(); ++index) {
        if (QWidget* const row = holder->layout()->itemAt(index)->widget()) {
            rows.append(row);
        }
    }
    return rows;
}

/**
 * The name a row is heard by: of a file, its words up to the first comma after the isolated name;
 * of a note, the name its player says.
 */
QString heardName(QWidget* row)
{
    if (row->objectName() == QLatin1String("attachmentFile")) {
        const QString spoken = row->accessibleName();
        const int end = spoken.indexOf(QChar(0x2069));
        return spoken.mid(1, end - 1);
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

class TestAirAttachmentsPanel : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void init();
    void cleanupTestCase();

    void theDossierOpensItOnFilesTheNewestFirst();
    void theGroupDossierOpensItFromFiles();
    void theTabsAreFilesAudioAndVoiceAndArrowsMoveAlong();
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

void TestAirAttachmentsPanel::cleanupTestCase()
{
    QDesktopServices::unsetUrlHandler(QStringLiteral("file"));
    Translator::translate(QStringLiteral("en"));
}

/**
 * The button "Attachments" of the "Files" section opens the panel over the dossier, as iOS pushes
 * its list: on Files, chosen and with the focus, the newest first, neither audio nor voice there.
 */
void TestAirAttachmentsPanel::theDossierOpensItOnFilesTheNewestFirst()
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
    QCOMPARE(panel->kind(), Air::AttachmentKind::File);
    AirSegment* const tabs = tabsOf(*panel);
    QVERIFY(tabs != nullptr);
    QCOMPARE(tabs->current(), 0);
    QVERIFY(tabs->choice(0)->hasFocus());
    QCOMPARE(heardNames(*panel),
             (QStringList{QStringLiteral("plan.pdf"), QStringLiteral("photo.jpg"),
                          QStringLiteral("notes.txt")}));
    // It stands over the dossier, which stays open under it.
    QVERIFY(dossier.isOpen());
    QCOMPARE(panel->parentWidget(), static_cast<QWidget*>(&dossier));
    QCOMPARE(panel->findChild<QLabel*>()->text(), QStringLiteral("Attachments"));
}

/** The group dossier opens the same panel from "Files" in its history, as the iOS row does. */
void TestAirAttachmentsPanel::theGroupDossierOpensItFromFiles()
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
    QCOMPARE(files->text(), QStringLiteral("Files"));
    QSignalSpy opens(dossier, &AirGroupDossier::fileOpenRequested);
    files->click();
    QVERIFY(dossier->attachments()->isOpen());
    QCOMPARE(heardNames(*dossier->attachments()), QStringList{QStringLiteral("minutes.pdf")});
    tabsOf(*dossier->attachments())->choice(1)->click();
    QCOMPARE(dossier->attachments()->kind(), Air::AttachmentKind::Audio);
    QCOMPARE(heardNames(*dossier->attachments()), QStringList{QStringLiteral("song.mp3")});
    QCOMPARE(opens.count(), 0);
}

/**
 * Files, Audio and Voice, in the words of iOS and in its order; the arrows go from one to the next
 * the way they stand, and Tab goes on from the tab chosen to the rows.
 */
void TestAirAttachmentsPanel::theTabsAreFilesAudioAndVoiceAndArrowsMoveAlong()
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
    panel->openOnFiles();
    AirSegment* const tabs = tabsOf(*panel);
    QCOMPARE(tabs->choice(0)->text(), QStringLiteral("Files"));
    QCOMPARE(tabs->choice(1)->text(), QStringLiteral("Audio"));
    QCOMPARE(tabs->choice(2)->text(), QStringLiteral("Voice"));
    QCOMPARE(tabs->choice(0)->isChecked(), true);

    QTest::keyClick(tabs->choice(0), Qt::Key_Right);
    QCOMPARE(panel->kind(), Air::AttachmentKind::Audio);
    QVERIFY(tabs->choice(1)->hasFocus());
    QVERIFY(tabs->choice(1)->isChecked());
    QCOMPARE(heardNames(*panel),
             (QStringList{QStringLiteral("song.mp3"), QStringLiteral("talk.flac")}));

    QTest::keyClick(tabs->choice(1), Qt::Key_Right);
    QCOMPARE(panel->kind(), Air::AttachmentKind::Voice);
    // A voice message is said as one, not by the name of its file.
    QCOMPARE(heardNames(*panel), (QStringList{QStringLiteral("Voice message"),
                                              QStringLiteral("Voice message")}));
    // Past the last, the arrow stays.
    QTest::keyClick(tabs->choice(2), Qt::Key_Right);
    QCOMPARE(panel->kind(), Air::AttachmentKind::Voice);
    QTest::keyClick(tabs->choice(2), Qt::Key_Left);
    QTest::keyClick(tabs->choice(1), Qt::Key_Left);
    QCOMPARE(panel->kind(), Air::AttachmentKind::File);
    QVERIFY(tabs->choice(0)->hasFocus());

    // Tab goes from the tabs to the first row, a file that is here.
    QTest::keyClick(tabs->choice(0), Qt::Key_Tab);
    QTest::keyClick(QApplication::focusWidget(), Qt::Key_Tab);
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
    panel->openOnFiles();
    auto* const empty = panel->findChild<QLabel*>(QStringLiteral("attachmentsEmpty"));
    QVERIFY(empty != nullptr);
    QVERIFY(!empty->isVisibleTo(panel));

    panel->showKind(Air::AttachmentKind::Voice);
    QVERIFY(empty->isVisibleTo(panel));
    QCOMPARE(empty->text(), QStringLiteral("Nothing here yet"));
    QVERIFY(rowsOf(*panel).isEmpty());

    // In Russian, as iOS says it.
    Translator::translate(QStringLiteral("ru"));
    QCOMPARE(empty->text(), QStringLiteral("Здесь пока пусто"));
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
    panel->openOnFiles();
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
 * says why, in the words of iOS for the first, and offers no folder.
 */
void TestAirAttachmentsPanel::aFileThatIsNotHereSaysWhy()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    Conversation chat;
    chat.files = {
        attachment(2, QStringLiteral("moved.pdf"), dir.filePath(QStringLiteral("moved.pdf"))),
        attachment(1, QStringLiteral("incoming.pdf"), QString())};
    QWidget host;
    host.resize(900, 700);
    AirDossier dossier(&host);
    dossier.setInfo(AirDossierInfo());
    dossier.attachments()->setSource(chat.read());
    host.show();
    dossier.open();
    AirAttachmentsPanel* const panel = dossier.attachments();
    panel->openOnFiles();
    QSignalSpy opens(panel, &AirAttachmentsPanel::fileOpenRequested);

    QAbstractButton* const moved = rowNamed(*panel, QStringLiteral("moved.pdf"));
    QAbstractButton* const incoming = rowNamed(*panel, QStringLiteral("incoming.pdf"));
    QVERIFY(moved && incoming);
    QVERIFY(!incoming->isEnabled());
    QVERIFY(incoming->accessibleName().endsWith(
        QStringLiteral(", This file has not been downloaded yet.")));
    QTRY_VERIFY(!moved->isEnabled());
    QVERIFY(moved->accessibleName().endsWith(
        QStringLiteral(", This file is no longer on this computer.")));
    for (QAbstractButton* const row : {moved, incoming}) {
        QVERIFY(!row->findChild<AirButton*>(QStringLiteral("attachmentFolder"))->isVisibleTo(row));
        row->click();
    }
    QCOMPARE(opens.count(), 0);
    QVERIFY(directOpens.urls.isEmpty());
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
    dossier.attachments()->openOnFiles();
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
    dossier.attachments()->openOnFiles();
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
    chat.files = {attachment(2, QStringLiteral("song.mp3"), QString()),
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
    panel->openOnFiles();
    QSignalSpy folds(panel, &AirFoldPanel::openChanged);
    QWidget* const planRow = rowsOf(*panel).value(0);
    QVERIFY(planRow != nullptr);
    planRow->setFocus(Qt::TabFocusReason);

    // It is coming: no path yet.
    chat.files.prepend(attachment(3, QStringLiteral("arrived.pdf"), QString()));
    panel->filesChanged();
    // Another change at once is read with it.
    panel->filesChanged();
    QTRY_COMPARE(heardNames(*panel),
                 (QStringList{QStringLiteral("arrived.pdf"), QStringLiteral("plan.pdf")}));
    QCOMPARE(folds.count(), 0);
    QVERIFY(panel->isOpen());
    QCOMPARE(panel->kind(), Air::AttachmentKind::File);
    QVERIFY(planRow->hasFocus());
    QVERIFY(!rowNamed(*panel, QStringLiteral("arrived.pdf"))->isEnabled());

    // It came whole.
    chat.files[0].path = arrived;
    panel->filesChanged();
    QTRY_VERIFY(rowNamed(*panel, QStringLiteral("arrived.pdf"))
                && rowNamed(*panel, QStringLiteral("arrived.pdf"))->isEnabled());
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
    panel->openOnFiles();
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
    QTRY_VERIFY(bar->maximum() > firstEnd);
    bar->setValue(bar->maximum());
    QTRY_COMPARE(rowsOf(*panel).size(), 450);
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
    dossier.attachments()->openOnFiles();
    QAbstractButton* const row = rowNamed(*dossier.attachments(), QStringLiteral("plan.pdf"));
    QVERIFY(row != nullptr);
    const QString spoken = row->accessibleName();
    QVERIFY2(spoken.contains(QStringLiteral("١٫٣")), qPrintable(spoken));
    QVERIFY2(spoken.contains(QStringLiteral("١٥:٣٢")), qPrintable(spoken));
    QCOMPARE(tabsOf(*dossier.attachments())->choice(0)->text(), QStringLiteral("الملفات"));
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
    panel->openOnFiles();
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
    panel->openOnFiles();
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
    // The arrow to the left goes on to Audio, the way the tabs stand.
    tabs->choice(0)->setFocus(Qt::TabFocusReason);
    QTest::keyClick(tabs->choice(0), Qt::Key_Left);
    QCOMPARE(panel->kind(), Air::AttachmentKind::Audio);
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
