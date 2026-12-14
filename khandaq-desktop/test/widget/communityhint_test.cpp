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


#include "src/chatlog/chatwidget.h"
#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/aircommunity.h"
#include "src/model/group.h"
#include "src/model/names/namerules.h"
#include "src/model/notes.h"
#include "src/model/sessionchatlog.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/widget/air/aircommunitycard.h"
#include "src/widget/air/airgroupdossier.h"
#include "src/widget/air/airlocal.h"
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
#include <QLabel>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <memory>
#include <tuple>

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

#ifdef NDEBUG
constexpr bool debugBuild = false;
#else
constexpr bool debugBuild = true;
#endif

QString isolatedName()
{
    return Names::isolate(QString::fromLatin1(Air::Community::name));
}
} // namespace

/**
 * KHANDAQ (task 32, docs/COMMUNITY-HINT.md): Khandaq Community explains itself on the desktop: the card at the top of
 * its chat until Got it, kept with the profile, never in another group nor in one left; the section of its dossier
 * while the profile is in it. The chat is a group a core founded here, never on a network, which the QA hook
 * (KHANDAQ_QA_COMMUNITY) names: a Debug build takes it for the Community in the card and the section, a Release build
 * does not, and this test, built the way its build is (NDEBUG), says which. KHANDAQ_COMMUNITY_HINT_SHOTS names a folder
 * for pictures of the card and the dossier, light and dark, in English and Arabic.
 */
class TestCommunityHint : public QObject
{
    Q_OBJECT
public:
    explicit TestCommunityHint(QString home_)
        : home{std::move(home_)}
    {
    }

private slots:
    void initTestCase();
    void init();
    void cleanup();
    void cleanupTestCase();
    void theCardStandsInTheCommunityUntilGotIt();
    void gotItLastsWhenTheChatOpensAgain();
    void anotherGroupShowsNoCard();
    void aGroupLeftShowsNoCard();
    void theDossierSaysWhatTheCommunityIs();
    void theCardKeepsItsWordsInSightAtAShortHeight();
    void theCardMirrorsFromRightToLeft();
    void shots();

private:
    void openForm();
    AirCommunityCard* card() const;
    QString chatIdHex() const;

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
    std::unique_ptr<AirLocal> local;
    std::unique_ptr<GroupChatForm> form;
};

void TestCommunityHint::initTestCase()
{
    // A Settings reads and writes the settings file of the Khandaq of this computer: it is made only when that file
    // lies in the home of the test.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        QSKIP("The settings would not stay in the test's home");
    }
    QVERIFY(QDir().mkpath(folder));
    Q_INIT_RESOURCE(translations);
    settings.reset(new Settings(messages));
    settings->setUseEmoticons(false);
    smileys.reset(new SmileyPack(*settings));
    std::ignore = smileys->getEmoticons();
    documents.reset(new DocumentCache(*smileys, *settings));
    settings->setThemeMode(Settings::ThemeMode::Light);
    AirStyle::instance().follow(*settings, style, nullptr);
    // A core that is never started or told of a node: it stays off every network.
    core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core for the group");
    }
    groupNumber = core->createGroup(QStringLiteral("QA Community"), TOX_GROUP_PRIVACY_STATE_PRIVATE);
    QVERIFY(groupNumber >= 0);
}

void TestCommunityHint::init()
{
    if (!core) {
        QSKIP("No core for the group");
    }
    Translator::translate(QStringLiteral("en"));
    settings->setThemeMode(Settings::ThemeMode::Light);
    // Every test starts from a profile that never pressed Got it.
    settings->setAirLocalStore(QByteArray());
    local.reset(new AirLocal(*settings));
    group.reset(new Group(groupNumber, core->getGroupPersistentId(static_cast<uint32_t>(groupNumber)),
                          QStringLiteral("QA Community"), false, QStringLiteral("Me"), *core, *core, friendList));
    dispatcher.reset(new NotesDispatcher(nullptr));
    log.reset(new SessionChatLog(*core, friendList, groupList));
    qputenv(Air::Community::qaCommunityVariable, chatIdHex().toLatin1());
}

void TestCommunityHint::cleanup()
{
    qunsetenv(Air::Community::qaCommunityVariable);
    form.reset();
    log.reset();
    dispatcher.reset();
    group.reset();
    local.reset();
}

void TestCommunityHint::cleanupTestCase()
{
    core.reset();
    documents.reset();
    smileys.reset();
    settings.reset();
}

void TestCommunityHint::openForm()
{
    form.reset(new GroupChatForm(*core, group.get(), *log, *dispatcher, *settings, *documents, *smileys, style,
                                 messages, friendList, groupList));
    form->resize(720, 560);
    form->setVisible(true);
    QVERIFY(QTest::qWaitForWindowExposed(form.get()));
    form->setAir(local.get(), nullptr);
    QTest::qWait(50);
}

AirCommunityCard* TestCommunityHint::card() const
{
    return form ? form->findChild<AirCommunityCard*>(QStringLiteral("communityHint")) : nullptr;
}

QString TestCommunityHint::chatIdHex() const
{
    return QString::fromLatin1(group->getPersistentId().getByteArray().toHex().toUpper());
}

void TestCommunityHint::theCardStandsInTheCommunityUntilGotIt()
{
    openForm();
    AirCommunityCard* const shown = card();
    QVERIFY(shown);
    QCOMPARE(shown->isVisibleTo(form.get()), debugBuild);
    if (!debugBuild) {
        QSKIP("A Release build takes no group for the QA Community");
    }
    auto* const title = shown->findChild<QLabel*>(QStringLiteral("communityHintTitle"));
    auto* const words = shown->findChild<QLabel*>(QStringLiteral("communityHintWords"));
    auto* const gotIt = shown->findChild<QAbstractButton*>(QStringLiteral("communityHintGotIt"));
    QVERIFY(title && words && gotIt);
    QCOMPARE(title->text(), QStringLiteral("What is this group?"));
    QCOMPARE(words->text(), AirStrings::text(AirStrings::Text::CommunityHintCard).arg(isolatedName()));
    QVERIFY(words->text().contains(QStringLiteral("click its name at the top")));
    QCOMPARE(gotIt->text(), QStringLiteral("Got it"));
    QCOMPARE(shown->accessibleName(), title->text());
    // It stands over the messages, under the pinned bar: above the transcript in the same column.
    auto* const transcript = form->findChild<ChatWidget*>();
    QVERIFY(transcript);
    QVERIFY(shown->mapTo(form.get(), QPoint(0, shown->height())).y()
            <= transcript->mapTo(form.get(), QPoint(0, 0)).y() + 1);
    QVERIFY(!local->communityHintSeen());

    gotIt->click();
    QVERIFY(!shown->isVisibleTo(form.get()));
    QVERIFY(local->communityHintSeen());
    // Written at once: the settings of the profile keep it.
    Air::LocalStore stored;
    stored.load(settings->getAirLocalStore(), QDateTime::currentDateTime());
    QVERIFY(stored.communityHintSeen());
}

void TestCommunityHint::gotItLastsWhenTheChatOpensAgain()
{
    if (!debugBuild) {
        QSKIP("A Release build takes no group for the QA Community");
    }
    openForm();
    QVERIFY(card()->isVisibleTo(form.get()));
    card()->findChild<QAbstractButton*>(QStringLiteral("communityHintGotIt"))->click();
    form.reset();
    // The next start: the store of the profile read again from its settings.
    local.reset(new AirLocal(*settings));
    QVERIFY(local->communityHintSeen());
    openForm();
    QVERIFY(!card()->isVisibleTo(form.get()));
}

void TestCommunityHint::anotherGroupShowsNoCard()
{
    qunsetenv(Air::Community::qaCommunityVariable);
    openForm();
    QVERIFY(card());
    QVERIFY(!card()->isVisibleTo(form.get()));
    // Nor while the hook names another group.
    qputenv(Air::Community::qaCommunityVariable, QByteArray(32, '\x5a').toHex());
    form.reset();
    openForm();
    QVERIFY(!card()->isVisibleTo(form.get()));
}

void TestCommunityHint::aGroupLeftShowsNoCard()
{
    group->setLeft(true);
    openForm();
    QVERIFY(!card()->isVisibleTo(form.get()));
    // Joined again: it is there once more until Got it.
    group->setLeft(false);
    QTest::qWait(20);
    QCOMPARE(card()->isVisibleTo(form.get()), debugBuild);
    group->setLeft(true);
    QTest::qWait(20);
    QVERIFY(!card()->isVisibleTo(form.get()));
    QVERIFY(!local->communityHintSeen());
}

void TestCommunityHint::theDossierSaysWhatTheCommunityIs()
{
    QWidget host;
    host.resize(1100, 800);
    auto* const dossier = new AirGroupDossier(&host);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    AirGroupInfo info;
    info.name = QString::fromLatin1(Air::Community::name);
    info.groupKey = QString::fromLatin1(Air::Community::chatIdHex);
    info.selfName = QStringLiteral("Amina");
    info.selfRole = Air::GroupRole::Member;
    dossier->setInfo(info);
    dossier->open();
    QLabel* const words = dossier->findChild<QLabel*>(QStringLiteral("groupCommunityHint"));
    QVERIFY(words);
    QVERIFY(words->isVisibleTo(dossier));
    QCOMPARE(words->text(), AirStrings::text(AirStrings::Text::CommunityHintInfo).arg(isolatedName()));
    QVERIFY(words->text().contains(QStringLiteral("leave it here")));
    bool titled = false;
    for (QLabel* const label : dossier->findChildren<QLabel*>()) {
        titled |= label->isVisibleTo(dossier) && label->text() == QStringLiteral("What is this group?");
    }
    QVERIFY(titled);
    // Got it or not, it is there.
    local->dismissCommunityHint();
    dossier->setInfo(info);
    QVERIFY(words->isVisibleTo(dossier));
    // Left: not there.
    info.left = true;
    dossier->setInfo(info);
    QVERIFY(!words->isVisibleTo(dossier));
    // Another group: not there; the QA group of a Debug build: there.
    info.left = false;
    info.name = QStringLiteral("Reading circle");
    info.groupKey = QString::fromLatin1(QByteArray(32, '\x0b').toHex().toUpper());
    dossier->setInfo(info);
    QVERIFY(!words->isVisibleTo(dossier));
    info.name = QStringLiteral("QA Community");
    info.groupKey = chatIdHex();
    dossier->setInfo(info);
    QCOMPARE(words->isVisibleTo(dossier), debugBuild);
}

void TestCommunityHint::theCardKeepsItsWordsInSightAtAShortHeight()
{
    if (!debugBuild) {
        QSKIP("A Release build takes no group for the QA Community");
    }
    openForm();
    form->resize(360, 320);
    QTest::qWait(50);
    AirCommunityCard* const shown = card();
    QVERIFY(shown->isVisibleTo(form.get()));
    auto* const gotIt = shown->findChild<QAbstractButton*>(QStringLiteral("communityHintGotIt"));
    // At most its share of the chat, Got it still in it.
    QVERIFY2(shown->height() <= shown->parentWidget()->height() * AirCommunityCard::heightShare + 2,
             qPrintable(QStringLiteral("%1 of %2").arg(shown->height()).arg(shown->parentWidget()->height())));
    QVERIFY(gotIt->isVisibleTo(form.get()));
    QVERIFY(shown->rect().contains(gotIt->geometry()));
}

void TestCommunityHint::theCardMirrorsFromRightToLeft()
{
    if (!debugBuild) {
        QSKIP("A Release build takes no group for the QA Community");
    }
    QString english;
    for (const QString& language : {QStringLiteral("en"), QStringLiteral("ar")}) {
        const bool rightToLeft = language == QStringLiteral("ar");
        Translator::translate(language);
        form.reset();
        openForm();
        AirCommunityCard* const shown = card();
        QVERIFY(shown->isVisibleTo(form.get()));
        QCOMPARE(shown->layoutDirection(), rightToLeft ? Qt::RightToLeft : Qt::LeftToRight);
        auto* const words = shown->findChild<QLabel*>(QStringLiteral("communityHintWords"));
        auto* const gotIt = shown->findChild<QAbstractButton*>(QStringLiteral("communityHintGotIt"));
        QVERIFY(words && gotIt);
        // Got it stands at the end: on the right from left to right, on the left from right to left.
        const int middle = gotIt->mapTo(shown, gotIt->rect().center()).x();
        QVERIFY2(rightToLeft ? middle < shown->width() / 2 : middle > shown->width() / 2,
                 qPrintable(QStringLiteral("%1: %2 of %3").arg(language).arg(middle).arg(shown->width())));
        // The words of the language, the name whole in them, kept apart from them.
        QVERIFY(words->text().contains(isolatedName()));
        if (rightToLeft) {
            QVERIFY(words->text() != english);
        } else {
            english = words->text();
        }
    }
    Translator::translate(QStringLiteral("en"));
}

void TestCommunityHint::shots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_COMMUNITY_HINT_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_COMMUNITY_HINT_SHOTS names no folder for the pictures");
    }
    if (!debugBuild) {
        QSKIP("A Release build takes no group for the QA Community");
    }
    QVERIFY(QDir().mkpath(folder));
    for (const QString& language : {QStringLiteral("en"), QStringLiteral("ar"), QStringLiteral("ru")}) {
        for (const bool dark : {false, true}) {
            Translator::translate(language);
            settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
            AirStyle::instance().follow(*settings, style, nullptr);
            const QString name = language + (dark ? QStringLiteral("-dark") : QStringLiteral("-light"));
            settings->setAirLocalStore(QByteArray());
            local.reset(new AirLocal(*settings));
            form.reset();
            openForm();
            form->resize(900, 620);
            QTest::qWait(80);
            QVERIFY(form->grab().save(QDir(folder).filePath(QStringLiteral("chat-") + name + QStringLiteral(".png"))));
            QWidget host;
            host.resize(1000, 700);
            auto* const dossier = new AirGroupDossier(&host);
            host.show();
            QVERIFY(QTest::qWaitForWindowExposed(&host));
            AirGroupInfo info;
            info.name = QString::fromLatin1(Air::Community::name);
            info.groupKey = QString::fromLatin1(Air::Community::chatIdHex);
            info.selfName = QStringLiteral("Amina");
            info.selfRole = Air::GroupRole::Member;
            dossier->setInfo(info);
            dossier->open();
            QTest::qWait(400);
            QVERIFY(host.grab().save(QDir(folder).filePath(QStringLiteral("dossier-") + name + QStringLiteral(".png"))));
        }
    }
    Translator::translate(QStringLiteral("en"));
    settings->setThemeMode(Settings::ThemeMode::Light);
    AirStyle::instance().follow(*settings, style, nullptr);
}

int main(int argc, char* argv[])
{
    // The form needs a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // A Settings reads and writes the settings of the home folder: the test gets a home of its own, which goes with it.
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    AirStyle::installFonts();
    TestCommunityHint test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "communityhint_test.moc"
