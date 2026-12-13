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
#include "src/model/chathistory.h"
#include "src/model/friend.h"
#include "src/model/imessagedispatcher.h"
#include "src/model/message.h"
#include "src/model/names/namerules.h"
#include "src/model/status.h"
#include "src/persistence/paths.h"
#include "src/persistence/profile.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/video/camerasource.h"
#include "src/widget/air/airchatparts.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtray.h"
#include "src/widget/chatformheader.h"
#include "src/widget/contentdialogmanager.h"
#include "src/widget/contentlayout.h"
#include "src/widget/form/chatform.h"
#include "src/widget/style.h"
#include "src/widget/tool/croppinglabel.h"
#include "src/widget/tool/imessageboxmanager.h"
#include "src/widget/translator.h"
#include "test/widget/deadlockwatch.h"

#include <QApplication>
#include <QDateTime>
#include <QDir>
#include <QFile>
#include <QLabel>
#include <QScrollArea>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QTimer>
#include <QtTest/QtTest>

#include <chrono>
#include <memory>

/**
 * KHANDAQ (09.12.2026): the window froze for good when the language changed from English to Arabic
 * or Persian while a chat with a person who is away had messages on their way. The chat's handler
 * of the change rebuilds the rows of its tray, as their times are written in the new digits; each
 * new row registered its handler while Translator::translate held its lock, which locked it again.
 *
 * Here the chat of a person who is away holds two messages in its tray. Each change of language
 * returns, the window goes on taking events, and the tray speaks the new language: its heading,
 * the hint of each row and the digits of each row's time.
 *
 * The person has a friend number toxcore does not know, and the dispatcher only says the messages
 * went: nothing goes to any network. The profile and its core never start.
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

/** Says each message went, and nothing comes back: they wait in the queue of the chat. */
class WaitingDispatcher : public IMessageDispatcher
{
public:
    std::pair<DispatchedMessageId, DispatchedMessageId> sendMessage(bool isAction,
                                                                    const QString& content) override
    {
        Message message;
        message.isAction = isAction;
        message.content = content;
        return send(message);
    }
    std::pair<DispatchedMessageId, DispatchedMessageId>
    sendExtendedMessage(const QString& content, ExtensionSet extensions) override
    {
        Message message;
        message.content = content;
        message.extensionSet = extensions;
        return send(message);
    }
    bool cancelMessage(DispatchedMessageId) override
    {
        return true;
    }

private:
    std::pair<DispatchedMessageId, DispatchedMessageId> send(Message message)
    {
        message.timestamp = QDateTime::currentDateTime();
        const DispatchedMessageId id = nextId++;
        emit messageSent(id, message);
        return {id, id};
    }

    DispatchedMessageId nextId{0};
};

/** A friend number toxcore of the test never gave anyone. */
constexpr uint32_t personNumber = 7;
const ToxPk personKey(QByteArray::fromHex(
    "6A1F0B33E1D3C4B5A69788796A5B4C3D2E1F00112233445566778899AABBCCDD"));
/** A person who gave no name: the app calls them "Contact #739B55". */
constexpr uint32_t namelessNumber = 8;
const ToxPk namelessKey(QByteArray::fromHex(
    "739B5510C2D3E4F5A6B7C8D9E0F1A2B3C4D5E6F708192A3B4C5D6E7F8091A2B3"));
/** A change of language takes a moment; only a deadlock takes this long. */
constexpr std::chrono::milliseconds changeLimit{10000};

/** The digits a language writes, from zero. */
struct Digits
{
    const char* language;
    char16_t zero;
};
} // namespace

class TestChatTrayLanguage : public QObject
{
    Q_OBJECT
public:
    explicit TestChatTrayLanguage(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void cleanupTestCase();

    void theTrayFollowsAChangeOfLanguageAndTheWindowGoesOn();
    void theHeadCallsAPersonWithNoNameInTheNewLanguage();

private:
    /** The rows of the tray that show now (a rebuilt row waits hidden for its deletion). */
    QList<AirQueueRow*> shownRows() const;
    /** Changes the language as Settings > Language does, under a watch for a hang. */
    void changeLanguage(const QString& language);
    /** The tray speaks the language in force, its times in its digits. */
    void checkTheTraySpeaks(const Digits& digits);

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
    std::unique_ptr<WaitingDispatcher> dispatcher;
    std::unique_ptr<ChatHistory> log;
    std::unique_ptr<ChatForm> form;
    /** The window's column: the head of the open chat above it, the chat in it. */
    std::unique_ptr<QWidget> column;
    ContentLayout* columnLayout = nullptr;
    Friend* person = nullptr;
};

void TestChatTrayLanguage::initTestCase()
{
    Q_INIT_RESOURCE(translations);
    // A profile is made where the settings of the Khandaq of this computer are: the test runs only
    // when that folder lies in the home of the test, so that no real profile is ever touched.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        QSKIP("The settings would not stay in the test's home");
    }
    QVERIFY(QDir().mkpath(folder));
    settings.reset(new Settings(messages));
    smileys.reset(new SmileyPack(*settings));
    documents.reset(new DocumentCache(*smileys, *settings));
    camera.reset(new CameraSource(*settings));
    AirStyle::instance().follow(*settings, style, nullptr);
    Air::OpenFailure failure;
    profile.reset(Profile::createProfile(QStringLiteral("khandaq-test-tray-language"), QString(),
                                         *settings, nullptr, *camera, messages, &failure));
    QVERIFY(profile);
    QVERIFY(profile->getHistory());

    changeLanguage(QStringLiteral("en"));
    friendList.reset(new FriendList());
    person = friendList->addFriend(personNumber, personKey, *settings);
    person->setName(QStringLiteral("Amina"));
    QVERIFY(!Status::isOnline(person->getStatus()));
    dialogs.reset(new ContentDialogManager(*friendList));
    dispatcher.reset(new WaitingDispatcher());
    log.reset(new ChatHistory(*person, profile->getHistory(), profile->getCore(), *settings,
                              *dispatcher, *friendList, groupList));
    form.reset(new ChatForm(*profile, person, *log, *dispatcher, *documents, *smileys, *camera,
                            *settings, style, messages, *dialogs, *friendList, groupList));
    column.reset(new QWidget());
    columnLayout = new ContentLayout(*settings, style, column.get());
    column->resize(720, 600);
    form->show(columnLayout);
    column->show();
    QVERIFY(QTest::qWaitForWindowExposed(column.get()));

    // Two messages to a person who is away: they wait in the tray.
    std::ignore = dispatcher->sendMessage(false, QStringLiteral("Salam, are you there?"));
    std::ignore = dispatcher->sendMessage(false, QStringLiteral("Call me when you can"));
    QCOMPARE(log->queuedMessages().size(), 2);
}

void TestChatTrayLanguage::cleanupTestCase()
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
    log.reset();
    dispatcher.reset();
    dialogs.reset();
    if (friendList) {
        friendList->clear();
    }
    friendList.reset();
    person = nullptr;
    profile.reset();
    camera.reset();
    documents.reset();
    smileys.reset();
    settings.reset();
}

QList<AirQueueRow*> TestChatTrayLanguage::shownRows() const
{
    QList<AirQueueRow*> rows;
    AirTray* const tray = form->findChild<AirTray*>();
    if (!tray) {
        return rows;
    }
    for (AirQueueRow* const row : tray->findChildren<AirQueueRow*>()) {
        if (row->isVisibleTo(tray)) {
            rows.append(row);
        }
    }
    return rows;
}

void TestChatTrayLanguage::changeLanguage(const QString& language)
{
    {
        const DeadlockWatch watch("a change of language to " + language.toStdString()
                                      + " with messages in the tray",
                                  changeLimit);
        settings->setTranslation(language);
        Translator::translate(settings->getTranslation());
    }
    // The window goes on taking events: a call queued now comes.
    bool came = false;
    QTimer::singleShot(0, this, [&came] { came = true; });
    QTRY_VERIFY_WITH_TIMEOUT(came, 2000);
    // What the rebuild threw away goes.
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
}

void TestChatTrayLanguage::checkTheTraySpeaks(const Digits& digits)
{
    AirTray* const tray = form->findChild<AirTray*>();
    QVERIFY(tray);
    QVERIFY(tray->isVisibleTo(column.get()));
    bool headed = false;
    for (const QLabel* const label : tray->findChildren<QLabel*>()) {
        headed = headed || label->text() == AirStrings::trayHeadText(2);
    }
    QVERIFY2(headed,
             qPrintable(QStringLiteral("no heading in %1").arg(QLatin1String(digits.language))));

    // A row put in the shown list shows once the event loop takes its queued show.
    QTRY_COMPARE(shownRows().size(), 2);
    const QList<AirQueueRow*> rows = shownRows();
    const QString hint = AirStrings::text(AirStrings::Text::TrayItemHint);
    for (AirQueueRow* const row : rows) {
        QCOMPARE(row->toolTip(), hint);
        // The row reads its time first: "H:mm, words, state". KHANDAQ (13.12.2026): its digits
        // are the language's, whatever the clock of this computer writes around them ("4:28 AM"
        // on a clock of 12 hours, as Windows in English has).
        const QString time = row->accessibleName().section(QStringLiteral(", "), 0, 0);
        const QString said = QStringLiteral("%1 in %2").arg(time, QLatin1String(digits.language));
        int figures = 0;
        for (const QChar c : time) {
            if (!c.isDigit()) {
                continue;
            }
            ++figures;
            QVERIFY2(c.unicode() >= digits.zero && c.unicode() <= digits.zero + 9,
                     qPrintable(said));
        }
        QVERIFY2(figures >= 3, qPrintable(said));
    }

    // The rows stand in view: the list under the heading is as tall as they are. Made again while
    // the tray showed, they took no room in it (09.12.2026, after a change to Arabic).
    const QScrollArea* const scroller = tray->findChild<QScrollArea*>();
    QVERIFY(scroller);
    const auto rowsHeight = [this] {
        int height = 0;
        for (const AirQueueRow* const row : shownRows()) {
            height += row->height();
        }
        return height;
    };
    QTRY_VERIFY2(rowsHeight() > 0 && scroller->height() >= rowsHeight(),
                 qPrintable(QStringLiteral("rows of %1 px under a list of %2 px in %3")
                                .arg(rowsHeight())
                                .arg(scroller->height())
                                .arg(QLatin1String(digits.language))));
}

void TestChatTrayLanguage::theTrayFollowsAChangeOfLanguageAndTheWindowGoesOn()
{
    // A failure in a helper returns from the helper alone: each step stops the test there.
#define STEP(call)                                                                                 \
    call;                                                                                          \
    if (QTest::currentTestFailed()) {                                                              \
        return;                                                                                    \
    }
    STEP(checkTheTraySpeaks({"en", u'0'}))
    const QString englishHint = AirStrings::text(AirStrings::Text::TrayItemHint);

    STEP(changeLanguage(QStringLiteral("ar")))
    QCOMPARE(Translator::locale().language(), QLocale::Arabic);
    STEP(checkTheTraySpeaks({"ar", u'\u0660'}))
    QVERIFY(AirStrings::text(AirStrings::Text::TrayItemHint) != englishHint);
    QCOMPARE(form->layoutDirection(), Qt::RightToLeft);

    STEP(changeLanguage(QStringLiteral("fa")))
    QCOMPARE(Translator::locale().language(), QLocale::Persian);
    STEP(checkTheTraySpeaks({"fa", u'\u06F0'}))
    QVERIFY(AirStrings::text(AirStrings::Text::TrayItemHint) != englishHint);

    STEP(changeLanguage(QStringLiteral("en")))
    STEP(checkTheTraySpeaks({"en", u'0'}))
    QCOMPARE(AirStrings::text(AirStrings::Text::TrayItemHint), englishHint);
    QCOMPARE(form->layoutDirection(), Qt::LeftToRight);
#undef STEP
}

/**
 * KHANDAQ (13.12.2026): a person who gave no name is called by the fallback label of the language
 * in force (NAMES.md §5.2). The chat of such a person was made while the profile opened in Russian;
 * after a change to English the list said "Contact #739B55", while the head of the open chat kept
 * "Контакт #739B55" and its tile the initial of the Russian word. The head takes the label of each
 * language now, its title and its tile.
 */
void TestChatTrayLanguage::theHeadCallsAPersonWithNoNameInTheNewLanguage()
{
    changeLanguage(QStringLiteral("ru"));
    if (QTest::currentTestFailed()) {
        return;
    }
    Friend* const nameless = friendList->addFriend(namelessNumber, namelessKey, *settings);
    ChatHistory namelessLog(*nameless, profile->getHistory(), profile->getCore(), *settings,
                            *dispatcher, *friendList, groupList);
    std::unique_ptr<ChatForm> namelessForm(new ChatForm(
        *profile, nameless, namelessLog, *dispatcher, *documents, *smileys, *camera, *settings,
        style, messages, *dialogs, *friendList, groupList));
    QWidget namelessColumn;
    ContentLayout* const namelessLayout = new ContentLayout(*settings, style, &namelessColumn);
    namelessColumn.resize(720, 600);
    namelessForm->show(namelessLayout);
    namelessColumn.show();
    QVERIFY(QTest::qWaitForWindowExposed(&namelessColumn));
    ChatFormHeader* const head = namelessColumn.findChild<ChatFormHeader*>();
    QVERIFY(head);
    CroppingLabel* const title = head->findChild<CroppingLabel*>(QStringLiteral("nameLabel"));
    AirTile* const tile = head->findChild<AirTile*>();
    QVERIFY(title);
    QVERIFY(tile);

    const QString key = namelessKey.toString();
    const QString russian = Names::fallbackLabel(key, Names::Role::Contact);
    QCOMPARE(title->fullText(), russian);
    QCOMPARE(tile->title(), russian);

    const QStringList languages = {QStringLiteral("en"), QStringLiteral("ar"),
                                   QStringLiteral("ru")};
    for (const QString& language : languages) {
        changeLanguage(language);
        if (QTest::currentTestFailed()) {
            break;
        }
        const QString label = Names::fallbackLabel(key, Names::Role::Contact);
        QVERIFY2(language == QStringLiteral("ru") || label != russian, qPrintable(language));
        QCOMPARE(nameless->getDisplayedName(), label);
        QCOMPARE(title->fullText(), label);
        QCOMPARE(tile->title(), label);
    }

    namelessLayout->clear();
    // The head is no child of the form: whoever showed it deletes it.
    delete head;
    namelessForm.reset();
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
    TestChatTrayLanguage test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "chattraylanguage_test.moc"
