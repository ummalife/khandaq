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

#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/airlargefiles.h"
#include "src/model/group.h"
#include "src/model/names/namerules.h"
#include "src/model/notes.h"
#include "src/model/sessionchatlog.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/form/groupchatform.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoresettings.h"

#include <QApplication>
#include <QDir>
#include <QFile>
#include <QLabel>
#include <QSignalSpy>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <tox/tox.h>

#include <memory>

/**
 * KHANDAQ (task 14, desktop part 2, docs/LARGE-FILES.md section 3): a send to a group that takes
 * more than 15 minutes at the pace of this computer asks first, with that time (task 24, D2);
 * Send in a personal chat asks the window for a person. The core of the test is never started, so
 * a file goes to one member, direct. The files are sparse: they take no room on the disk.
 */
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
    bool askQuestion(const QString&, const QString&, const QString&, const QString&,
                     bool defaultAns, bool) override
    {
        return defaultAns;
    }
    void confirmExecutableOpen(const QFileInfo&) override {}
};

/** The question that is up over the form, if one is. */
AirDialog* questionOver(QWidget* form)
{
    for (AirDialog* const dialog : form->window()->findChildren<AirDialog*>()) {
        if (dialog->isVisible()) {
            return dialog;
        }
    }
    return nullptr;
}

AirButton* buttonOf(QWidget* dialog, const char* name)
{
    return dialog->findChild<AirButton*>(QLatin1String(name));
}

/** Whether a line of the dialog shows these words. */
bool says(QWidget* dialog, const QString& words)
{
    for (const QLabel* const label : dialog->findChildren<QLabel*>()) {
        if (label->isVisible() && label->text().contains(words)) {
            return true;
        }
    }
    return false;
}
} // namespace

class TestGroupLongSend : public QObject
{
    Q_OBJECT
public:
    explicit TestGroupLongSend(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void init();
    void cleanup();
    void cleanupTestCase();

    void aSendThatTakesMoreThan15MinutesAsksFirstWithItsTime();
    void aSendThatDoesNotAskGoesAtOnce();
    void aFileAPersonalChatDoesNotTakeLeavesOnlyTheGroup();

private:
    /** A sparse file of size bytes named name in the folder of the test. */
    QString sparse(const QString& name, qint64 size);
    /** Clicks the button of the question up now; it goes. */
    void answer(const char* button);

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
    std::unique_ptr<GroupChatForm> form;
    std::unique_ptr<QTemporaryDir> files;
};

void TestGroupLongSend::initTestCase()
{
    // A Settings reads and writes the settings file of the Khandaq of this computer: it is made
    // only when that file lies in the home of the test.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        QSKIP("The settings would not stay in the test's home");
    }
    settings.reset(new Settings(messages));
    smileys.reset(new SmileyPack(*settings));
    documents.reset(new DocumentCache(*smileys, *settings));
    AirStyle::instance().follow(*settings, style, nullptr);
    // A core that is never started or told of a node: it stays off every network, and a file
    // goes to one member at its pace (Core::groupSendPace).
    core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core for the group");
    }
    groupNumber = core->createGroup(QStringLiteral("Course"), TOX_GROUP_PRIVACY_STATE_PRIVATE);
    QVERIFY(groupNumber >= 0);
}

void TestGroupLongSend::init()
{
    if (!core) {
        QSKIP("No core for the group");
    }
    group.reset(new Group(groupNumber,
                          core->getGroupPersistentId(static_cast<uint32_t>(groupNumber)),
                          QStringLiteral("Course"), false, QStringLiteral("Me"), *core, *core,
                          friendList));
    dispatcher.reset(new NotesDispatcher(nullptr));
    log.reset(new SessionChatLog(*core, friendList, groupList));
    form.reset(new GroupChatForm(*core, group.get(), *log, *dispatcher, *settings, *documents,
                                 *smileys, style, messages, friendList, groupList));
    form->resize(720, 560);
    form->setVisible(true);
    QVERIFY(QTest::qWaitForWindowExposed(form.get()));
    files.reset(new QTemporaryDir());
    QVERIFY(files->isValid());
}

void TestGroupLongSend::cleanup()
{
    form.reset();
    log.reset();
    dispatcher.reset();
    group.reset();
    files.reset();
}

void TestGroupLongSend::cleanupTestCase()
{
    core.reset();
    documents.reset();
    smileys.reset();
    settings.reset();
}

QString TestGroupLongSend::sparse(const QString& name, qint64 size)
{
    const QString path = files->filePath(name);
    QFile file(path);
    if (!file.open(QIODevice::WriteOnly) || !file.resize(size)) {
        return QString();
    }
    return path;
}

void TestGroupLongSend::answer(const char* button)
{
    AirDialog* const dialog = questionOver(form.get());
    QVERIFY(dialog);
    AirButton* const chosen = buttonOf(dialog, button);
    QVERIFY(chosen);
    QTest::mouseClick(chosen, Qt::LeftButton, Qt::NoModifier, chosen->rect().center());
    QTRY_VERIFY(!questionOver(form.get()));
}

void TestGroupLongSend::aSendThatTakesMoreThan15MinutesAsksFirstWithItsTime()
{
    const QString path = sparse(QStringLiteral("course.mp4"), 600000000);
    QVERIFY(!path.isEmpty());
    int toGroup = 0;
    const auto send = [&toGroup] { ++toGroup; };
    QSignalSpy personal(form.get(), &GroupChatForm::personalSendAsked);

    // 600 MB to one member at 512 KiB/s: 1,145 s, "About 19 min".
    QVERIFY(form->askLongSend({path}, QStringLiteral("Lesson 1"), false,
                              Air::LargeFiles::capBytes, send));
    AirDialog* dialog = questionOver(form.get());
    QVERIFY(dialog);
    QVERIFY(says(dialog, QStringLiteral("Send to the group?")));
    QVERIFY(says(dialog, Names::isolate(QStringLiteral("course.mp4")) + QStringLiteral(", 600 MB")));
    QVERIFY(says(dialog, QStringLiteral("About 19 min to reach everyone.")));
    QCOMPARE(buttonOf(dialog, "dialogConfirm")->text(), QStringLiteral("Send"));
    QCOMPARE(buttonOf(dialog, "dialogChoice0")->text(), QStringLiteral("Send in a personal chat"));
    QCOMPARE(toGroup, 0);

    // Send in a personal chat: the window is asked for a person; nothing goes to the group.
    answer("dialogChoice0");
    QCOMPARE(personal.count(), 1);
    QCOMPARE(personal.at(0).at(0).toStringList(), QStringList{path});
    QCOMPARE(personal.at(0).at(1).toString(), QStringLiteral("Lesson 1"));
    QCOMPARE(personal.at(0).at(2).toBool(), false);
    QCOMPARE(toGroup, 0);

    // Cancel sends nothing.
    QVERIFY(form->askLongSend({path}, QString(), false, Air::LargeFiles::capBytes, send));
    answer("dialogCancel");
    QCOMPARE(toGroup, 0);
    QCOMPARE(personal.count(), 1);

    // Send sends it to the group, once.
    QVERIFY(form->askLongSend({path}, QString(), false, Air::LargeFiles::capBytes, send));
    answer("dialogConfirm");
    QCOMPARE(toGroup, 1);
    QCOMPARE(personal.count(), 1);

    // Two files count together, 1.2 GB: about 38 min; and no name is said.
    const QString other = sparse(QStringLiteral("course2.mp4"), 600000000);
    QVERIFY(form->askLongSend({path, other}, QString(), true, Air::LargeFiles::capBytes, send));
    dialog = questionOver(form.get());
    QVERIFY(dialog);
    QVERIFY(!says(dialog, QStringLiteral("course.mp4")));
    QVERIFY(says(dialog, QStringLiteral("About 38 min to reach everyone.")));
    answer("dialogCancel");

    // KHANDAQ (task 24, D2): a second over 15 minutes asks, at any size: 471,859,201 bytes to one
    // member take 901 s, said "About 15 min".
    const QString quarter = sparse(QStringLiteral("quarter.zip"), 471859201);
    QVERIFY(form->askLongSend({quarter}, QString(), false, Air::LargeFiles::capBytes, send));
    dialog = questionOver(form.get());
    QVERIFY(dialog);
    QVERIFY(says(dialog, QStringLiteral("About 15 min to reach everyone.")));
    answer("dialogCancel");
    QCOMPARE(toGroup, 1);
}

void TestGroupLongSend::aSendThatDoesNotAskGoesAtOnce()
{
    int toGroup = 0;
    const auto send = [&toGroup] { ++toGroup; };
    // KHANDAQ (task 24, D2): 15 minutes to one member are no long send: 471,859,200 bytes, 900 s.
    const QString edge = sparse(QStringLiteral("edge.zip"), 471859200);
    QVERIFY(!form->askLongSend({edge}, QString(), false, Air::LargeFiles::capBytes, send));
    // Nor are a photo and a video of a few MB, together too.
    const QString photo = sparse(QStringLiteral("photo.jpg"), 3000000);
    const QString video = sparse(QStringLiteral("clip.mp4"), 40000000);
    QVERIFY(!form->askLongSend({photo, video}, QStringLiteral("Lesson 2"), true,
                               Air::LargeFiles::groupSendCapBytes, send));
    // A file over the group's cap is refused by the send itself: it asks nothing.
    const QString big = sparse(QStringLiteral("big.zip"), 600000000);
    QVERIFY(!form->askLongSend({big}, QString(), false, Air::LargeFiles::v1GroupCapBytes, send));
    QVERIFY(!questionOver(form.get()));
    QCOMPARE(toGroup, 0);
}

void TestGroupLongSend::aFileAPersonalChatDoesNotTakeLeavesOnlyTheGroup()
{
    // Only with a group that took more than a person: one over the cap of a personal chat.
    const QString huge = sparse(QStringLiteral("disk.img"), Air::LargeFiles::capBytes + 1);
    QVERIFY(!huge.isEmpty());
    QVERIFY(form->askLongSend({huge}, QString(), false, 2 * Air::LargeFiles::capBytes, [] {}));
    AirDialog* const dialog = questionOver(form.get());
    QVERIFY(dialog);
    QVERIFY(!buttonOf(dialog, "dialogChoice0"));
    QVERIFY(says(dialog, QStringLiteral("A personal chat takes files up to 2 GB.")));
    answer("dialogCancel");
}

int main(int argc, char* argv[])
{
    // The form needs a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // A Settings reads and writes the settings of the home folder: the test gets a home of its
    // own, which goes with it.
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    TestGroupLongSend test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "grouplongsend_test.moc"
