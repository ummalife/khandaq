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
#include "src/core/toxpk.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/airstart.h"
#include "src/model/air/airwallpaper.h"
#include "src/model/friend.h"
#include "src/model/group.h"
#include "src/model/links/links.h"
#include "src/model/notes.h"
#include "src/model/sessionchatlog.h"
#include "src/persistence/paths.h"
#include "src/persistence/profile.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/video/camerasource.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/chatformheader.h"
#include "src/widget/contentdialogmanager.h"
#include "src/widget/contentlayout.h"
#include "src/widget/form/chatform.h"
#include "src/widget/form/groupchatform.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"
#include "src/widget/translator.h"

#include <QApplication>
#include <QClipboard>
#include <QDir>
#include <QFile>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <tox/tox.h>

#include <memory>

/**
 * KHANDAQ (task 16, hand pass 08.12.2026): the row Wallpaper of a dossier that stays open says the wallpaper its chat
 * draws now (design/DESIGN.md, "A wallpaper for one chat, in detail"): the chat's own, or Same as all chats, after
 * the chat's page is applied from the chat's menu, after a change of the wallpaper of every chat, after Reset for
 * this chat and after Restore default appearance. By hand on macOS the row kept "Same as all chats" for a chat whose
 * own entry was None until the dossier was opened again. KHANDAQ (GRP-30): the link the dossier of an open group
 * copies carries the name the group shows, as the phones name it (Air::groupLinkName), from what toxcore holds. The
 * profile and its core never start: nothing goes to any network.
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

/** A friend number toxcore of the test never gave anyone. */
constexpr uint32_t personNumber = 7;
const ToxPk personKey(QByteArray::fromHex(
    "6A1F0B33E1D3C4B5A69788796A5B4C3D2E1F00112233445566778899AABBCCDD"));

Air::Wallpaper::Entry noneEntry()
{
    return Air::Wallpaper::Entry();
}

Air::Wallpaper::Entry khatamEntry()
{
    Air::Wallpaper::Entry entry;
    entry.kind = Air::Wallpaper::Kind::Pattern;
    entry.pattern = Air::Wallpaper::Pattern::Khatam;
    return entry;
}
} // namespace

class TestChatDossierWallpaper : public QObject
{
    Q_OBJECT
public:
    explicit TestChatDossierWallpaper(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void cleanup();
    void cleanupTestCase();

    void anOpenDossierOfAPersonSaysWhatTheChatDrawsNow();
    void anOpenDossierOfAGroupSaysWhatTheGroupDrawsNow();
    void theLinkOfAGroupGoesByTheNameItShows();

private:
    /** The form takes the window's column, as Widget gives it to an open chat, and its dossier unfolds. */
    void openWithDossier(GenericChatForm& form);
    /** The words of the row Wallpaper of the dossier unfolded over the column. */
    QString wallpaperRow(const QString& name) const;

    const QString home;
    QuietMessages messages;
    std::unique_ptr<Settings> settings;
    Style style;
    std::unique_ptr<SmileyPack> smileys;
    std::unique_ptr<DocumentCache> documents;
    std::unique_ptr<CameraSource> camera;
    std::unique_ptr<Profile> profile;
    std::unique_ptr<FriendList> friendList;
    GroupList groupList;
    std::unique_ptr<ContentDialogManager> dialogs;
    std::unique_ptr<SessionChatLog> log;
    std::unique_ptr<NotesDispatcher> dispatcher;
    std::unique_ptr<Group> group;
    std::unique_ptr<GenericChatForm> form;
    /** The window's column: the head of the open chat above it, the chat in it. */
    std::unique_ptr<QWidget> column;
    ContentLayout* columnLayout = nullptr;
};

void TestChatDossierWallpaper::initTestCase()
{
    // A profile is made where the settings of the Khandaq of this computer are: the test runs only
    // when that folder lies in the home of the test, so that no real profile is ever touched.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        QSKIP("The settings would not stay in the test's home");
    }
    QVERIFY(QDir().mkpath(folder));
    // The names of the patterns are in the language of the app, as the row says them.
    Q_INIT_RESOURCE(translations);
    Translator::translate(QStringLiteral("en"));
    settings.reset(new Settings(messages));
    smileys.reset(new SmileyPack(*settings));
    documents.reset(new DocumentCache(*smileys, *settings));
    camera.reset(new CameraSource(*settings));
    AirStyle::instance().follow(*settings, style, nullptr);
    Air::OpenFailure failure;
    profile.reset(Profile::createProfile(QStringLiteral("khandaq-test-dossier-wallpaper"), QString(),
                                         *settings, nullptr, *camera, messages, &failure));
    QVERIFY(profile);
}

void TestChatDossierWallpaper::cleanup()
{
    ChatFormHeader* const head = column ? column->findChild<ChatFormHeader*>() : nullptr;
    if (columnLayout) {
        columnLayout->clear();
    }
    // The head is no child of the form: whoever showed it deletes it.
    delete head;
    form.reset();
    column.reset();
    columnLayout = nullptr;
    group.reset();
    dispatcher.reset();
    log.reset();
    dialogs.reset();
    if (friendList) {
        friendList->clear();
    }
    friendList.reset();
    if (settings) {
        settings->restoreDefaultAppearance();
    }
}

void TestChatDossierWallpaper::cleanupTestCase()
{
    profile.reset();
    camera.reset();
    documents.reset();
    smileys.reset();
    settings.reset();
}

void TestChatDossierWallpaper::openWithDossier(GenericChatForm& chatForm)
{
    column.reset(new QWidget());
    columnLayout = new ContentLayout(*settings, style, column.get());
    column->resize(900, 640);
    chatForm.show(columnLayout);
    column->show();
    QVERIFY(QTest::qWaitForWindowExposed(column.get()));
    // A click on the name in the head unfolds the dossier, as a person does it.
    ChatFormHeader* const head = column->findChild<ChatFormHeader*>();
    QVERIFY(head);
    emit head->dossierToggled();
    QCoreApplication::processEvents();
}

QString TestChatDossierWallpaper::wallpaperRow(const QString& name) const
{
    const AirButton* const row = column ? column->findChild<AirButton*>(name) : nullptr;
    return row && row->isVisibleTo(column.get()) ? row->text() : QStringLiteral("(no row)");
}

void TestChatDossierWallpaper::anOpenDossierOfAPersonSaysWhatTheChatDrawsNow()
{
    friendList.reset(new FriendList());
    Friend* const person = friendList->addFriend(personNumber, personKey, *settings);
    person->setName(QStringLiteral("Amina"));
    dialogs.reset(new ContentDialogManager(*friendList));
    log.reset(new SessionChatLog(profile->getCore(), *friendList, groupList));
    dispatcher.reset(new NotesDispatcher(nullptr));
    form.reset(new ChatForm(*profile, person, *log, *dispatcher, *documents, *smileys, *camera, *settings,
                            style, messages, *dialogs, *friendList, groupList));
    openWithDossier(*form);
    const QString row = QStringLiteral("dossierWallpaper");
    QCOMPARE(wallpaperRow(row), QStringLiteral("Same as all chats"));

    // The chat's page applied from its menu writes its entry while the dossier stays open: None of its own.
    settings->setChatWallpaperOf(personKey.toString(), noneEntry());
    QCOMPARE(wallpaperRow(row), QStringLiteral("None"));
    // The wallpaper of every chat changes nothing of a chat that has its own.
    settings->setChatWallpaper(khatamEntry());
    QCOMPARE(wallpaperRow(row), QStringLiteral("None"));
    settings->setChatWallpaperOf(personKey.toString(), khatamEntry());
    QCOMPARE(wallpaperRow(row), QStringLiteral("Khatam"));
    // Reset for this chat, and Restore default appearance, take the chat's own away.
    settings->resetChatWallpaperOf(personKey.toString());
    QCOMPARE(wallpaperRow(row), QStringLiteral("Same as all chats"));
    settings->setChatWallpaperOf(personKey.toString(), noneEntry());
    QCOMPARE(wallpaperRow(row), QStringLiteral("None"));
    settings->restoreDefaultAppearance();
    QCOMPARE(wallpaperRow(row), QStringLiteral("Same as all chats"));
}

void TestChatDossierWallpaper::anOpenDossierOfAGroupSaysWhatTheGroupDrawsNow()
{
    Core& core = profile->getCore();
    const int number = core.createGroup(QStringLiteral("Reading circle"), TOX_GROUP_PRIVACY_STATE_PRIVATE);
    QVERIFY(number >= 0);
    friendList.reset(new FriendList());
    group.reset(new Group(number, core.getGroupPersistentId(static_cast<uint32_t>(number)),
                          QStringLiteral("Reading circle"), false, QStringLiteral("Me"), core, core,
                          *friendList));
    log.reset(new SessionChatLog(core, *friendList, groupList));
    dispatcher.reset(new NotesDispatcher(nullptr));
    form.reset(new GroupChatForm(core, group.get(), *log, *dispatcher, *settings, *documents, *smileys, style,
                                 messages, *friendList, groupList));
    openWithDossier(*form);
    const QString row = QStringLiteral("groupWallpaper");
    const QString key = group->getPersistentId().toString();
    QCOMPARE(wallpaperRow(row), QStringLiteral("Same as all chats"));

    settings->setChatWallpaperOf(key, noneEntry());
    QCOMPARE(wallpaperRow(row), QStringLiteral("None"));
    settings->setChatWallpaper(khatamEntry());
    QCOMPARE(wallpaperRow(row), QStringLiteral("None"));
    settings->resetChatWallpaperOf(key);
    QCOMPARE(wallpaperRow(row), QStringLiteral("Same as all chats"));
    settings->setChatWallpaperOf(key, khatamEntry());
    QCOMPARE(wallpaperRow(row), QStringLiteral("Khatam"));
    settings->restoreDefaultAppearance();
    QCOMPARE(wallpaperRow(row), QStringLiteral("Same as all chats"));
}

/**
 * KHANDAQ (GRP-30, docs/LINKS.md section 5): Copy link of the dossier of an open group copies its
 * link with the name the group shows, as the phones name it: its topic, else its name, as toxcore
 * holds them, cleaned for showing; a topic with nothing to show, an emoji the app never draws or a
 * joiner alone, names nothing. Of a group we left, the name this device kept: read in
 * GroupChatForm::dossierInfo, since the test has no store that would show the key of one.
 */
void TestChatDossierWallpaper::theLinkOfAGroupGoesByTheNameItShows()
{
    Core& core = profile->getCore();
    const int number = core.createGroup(QStringLiteral("Study circle"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(number >= 0);
    friendList.reset(new FriendList());
    group.reset(new Group(number, core.getGroupPersistentId(static_cast<uint32_t>(number)),
                          QStringLiteral("Study circle"), false, QStringLiteral("Me"), core, core,
                          *friendList));
    log.reset(new SessionChatLog(core, *friendList, groupList));
    dispatcher.reset(new NotesDispatcher(nullptr));
    form.reset(new GroupChatForm(core, group.get(), *log, *dispatcher, *settings, *documents, *smileys, style,
                                 messages, *friendList, groupList));
    openWithDossier(*form);
    ChatFormHeader* const head = column->findChild<ChatFormHeader*>();
    QVERIFY(head);
    const QString key = group->getPersistentId().toString();
    const auto named = [&key](const QString& name) {
        return Links::buildLink(QLatin1String(Links::groupKind), key, name);
    };
    // What Copy link copies, the dossier closed and opened again first: it reads the group as it opens.
    const auto copied = [this, head](bool reopen) {
        if (reopen) {
            emit head->dossierToggled();
            emit head->dossierToggled();
            QCoreApplication::processEvents();
        }
        AirButton* const copy = column->findChild<AirButton*>(QStringLiteral("groupCopyLink"));
        if (!copy || !copy->isVisibleTo(column.get())) {
            return QStringLiteral("(no Copy link)");
        }
        QApplication::clipboard()->clear();
        copy->click();
        return QApplication::clipboard()->text();
    };

    QCOMPARE(copied(false), named(QStringLiteral("Study circle")));
    core.changeGroupTitle(number, QStringLiteral("Reading"));
    QCOMPARE(core.getGroupTopic(number), QStringLiteral("Reading"));
    QCOMPARE(copied(true), named(QStringLiteral("Reading")));
    for (const QString& nothing : {QStringLiteral("🍺"), QStringLiteral("\u200D")}) {
        core.changeGroupTitle(number, nothing);
        QCOMPARE(core.getGroupTopic(number), nothing);
        QCOMPARE(copied(true), named(QStringLiteral("Study circle")));
    }
}

int main(int argc, char* argv[])
{
    // The form needs a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // The profile and its settings go to a home of the test's own (CFFIXED_USER_HOME for the
    // folders macOS gives), which goes with it.
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        qputenv("CFFIXED_USER_HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    TestChatDossierWallpaper test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "chatdossierwallpaper_test.moc"
