
/*
    Copyright © 2019 by The qTox Project Contributors

    This file is part of qTox, a Qt-based graphical interface for Tox.

    qTox is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    qTox is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with qTox.  If not, see <http://www.gnu.org/licenses/>.
*/

#include "src/model/notificationgenerator.h"
#include "src/friendlist.h"
#include "src/model/names/namerules.h"
#include "src/widget/air/airstrings.h"

#include "mock/mockcoreidhandler.h"
#include "mock/mockgroupquery.h"

#include <QCoreApplication>
#include <QLocale>
#include <QObject>
#include <QTranslator>
#include <QtTest/QtTest>

namespace
{
    class MockNotificationSettings : public INotificationSettings
    {
    public:
        virtual bool getNotify() const override { return true; }

        virtual void setNotify(bool newValue) override { std::ignore = newValue; }

        virtual bool getShowWindow() const override { return true; }
        virtual void setShowWindow(bool newValue) override { std::ignore = newValue; }

        virtual bool getDesktopNotify() const override { return true; }
        virtual void setDesktopNotify(bool enabled) override { std::ignore = enabled; }

        virtual bool getNotifySound() const override { return true; }
        virtual void setNotifySound(bool newValue) override { std::ignore = newValue; }

        virtual Air::Notify::Level getNotifyLevel() const override { return level; }
        virtual void setNotifyLevel(Air::Notify::Level newLevel) override
        {
            level = newLevel;
            nameless = false;
        }
        virtual bool getNotifyNameless() const override { return nameless; }

        /** A profile of before with Hide message text on, as it comes over (DESIGN-spaces.md 9.2). */
        void moveFromHide()
        {
            level = Air::Notify::Level::NoText;
            nameless = true;
        }

        virtual bool getBusySound() const override { return true; }
        virtual void setBusySound(bool newValue) override { std::ignore = newValue; }

        virtual bool getGroupAlwaysNotify() const override { return true; }
        virtual void setGroupAlwaysNotify(bool newValue) override { std::ignore = newValue; }
    private:
        Air::Notify::Level level = Air::Notify::Level::Normal;
        bool nameless = false;
    };

    /** A name as notifications put it into their words: isolated (NAMES.md §6.2). */
    QString isolated(const char* name)
    {
        return Names::isolate(QString::fromUtf8(name));
    }

} // namespace

class TestNotificationGenerator : public QObject
{
    Q_OBJECT

private slots:
    void initTestCase();
    void init();
    void testSingleFriendMessage();
    void testMultipleFriendMessages();
    void testNotificationClear();
    void testGroupMessage();
    void testGroupMessageOfMemberWhoLeft();
    void testMultipleGroupMessages();
    void testMultipleFriendSourceMessages();
    void testMultipleGroupSourceMessages();
    void testMixedSourceMessages();
    void testFileTransfer();
    void testFileTransferAfterMessage();
    void testVoiceNoteTransfer();
    void testGroupInvitation();
    void testGroupInviteUncounted();
    void testFriendRequest();
    void testFriendRequestUncounted();
    void testSimpleFriendMessage();
    void testSimpleFileTransfer();
    void testSimpleGroupMessage();
    void testSimpleFriendRequest();
    void testSimpleGroupInvite();
    void testSimpleMessageToggle();
    void testVideoAndPhotoTransfer();
    void testFriendReaction();
    void testGroupReaction();
    void testReactionUncounted();
    void testSimpleReaction();
    void testReactionWords();
    void testReactionInRussian();
    void testNoTextNamesWhoWithoutTheWords();
    void testNoSenderShowsTheWordsAlone();
    void testACallSaysItAtEveryLevel();
    void testRequestsAndInvitationsByLevel();
    void testPickingALevelEndsTheNamelessOne();

private:
    std::unique_ptr<MockNotificationSettings> notificationSettings;
    std::unique_ptr<NotificationGenerator> notificationGenerator;
    std::unique_ptr<MockGroupQuery> groupQuery;
    std::unique_ptr<MockCoreIdHandler> coreIdHandler;
    std::unique_ptr<FriendList> friendList;
};

void TestNotificationGenerator::initTestCase()
{
    // File sizes are written in the interface language; before a language is loaded that is the
    // default locale, fixed here so the numbers do not depend on the machine.
    QLocale::setDefault(QLocale(QLocale::English, QLocale::UnitedStates));
}

void TestNotificationGenerator::init()
{
    friendList.reset(new FriendList());
    notificationSettings.reset(new MockNotificationSettings());
    notificationGenerator.reset(new NotificationGenerator(*notificationSettings, nullptr));
    groupQuery.reset(new MockGroupQuery());
    coreIdHandler.reset(new MockCoreIdHandler());
}

void TestNotificationGenerator::testSingleFriendMessage()
{
    Friend f(0, ToxPk());
    f.setName("Friend name");
    auto notificationData = notificationGenerator->friendMessageNotification(&f, "test");
    QVERIFY(notificationData.title == "Friend name");
    QVERIFY(notificationData.message == "test");
}

void TestNotificationGenerator::testMultipleFriendMessages()
{
    Friend f(0, ToxPk());
    f.setName("Friend name");
    notificationGenerator->friendMessageNotification(&f, "test");
    auto notificationData = notificationGenerator->friendMessageNotification(&f, "test2");
    QCOMPARE(notificationData.title, QStringLiteral("2 message(s) from ") + isolated("Friend name"));
    QVERIFY(notificationData.message == "test2");

    notificationData = notificationGenerator->friendMessageNotification(&f, "test3");
    QCOMPARE(notificationData.title, QStringLiteral("3 message(s) from ") + isolated("Friend name"));
    QVERIFY(notificationData.message == "test3");
}

void TestNotificationGenerator::testNotificationClear()
{
    Friend f(0, ToxPk());
    f.setName("Friend name");

    notificationGenerator->friendMessageNotification(&f, "test");

    // On notification clear we shouldn't see a notification count from the friend
    notificationGenerator->onNotificationActivated();

    auto notificationData = notificationGenerator->friendMessageNotification(&f, "test2");
    QVERIFY(notificationData.title == "Friend name");
    QVERIFY(notificationData.message == "test2");
}

void TestNotificationGenerator::testGroupMessage()
{
    Group g(0, GroupId(0), "groupName", false, "selfName", *groupQuery, *coreIdHandler, *friendList);
    // A member other than us: the mocks give us the key of peer 0, which shows our own name.
    auto sender = groupQuery->getGroupPeerPk(0, 1);
    g.updateUsername(sender, "Sender");

    auto notificationData = notificationGenerator->groupMessageNotification(&g, sender, "test");
    QVERIFY(notificationData.title == "groupName");
    QCOMPARE(notificationData.message, isolated("Sender") + QStringLiteral(": test"));
}

/**
 * KHANDAQ (group notify parity, 2026-11-20): the author left before the notification of their
 * message: the words alone, as the band in the window says them, never ": test2".
 */
void TestNotificationGenerator::testGroupMessageOfMemberWhoLeft()
{
    Group g(0, GroupId(0), "groupName", false, "selfName", *groupQuery, *coreIdHandler, *friendList);
    g.regeneratePeerList();
    const ToxPk sender = groupQuery->getGroupPeerPk(0, 1);
    g.updateUsername(sender, "Sender");
    QCOMPARE(notificationGenerator->groupMessageNotification(&g, sender, "test").message,
             isolated("Sender") + QStringLiteral(": test"));

    // Only we are in the group now.
    groupQuery->setAsEmptyGroup();
    g.regeneratePeerList();
    QVERIFY(g.resolveToxPk(sender).isEmpty());
    auto notificationData = notificationGenerator->groupMessageNotification(&g, sender, "test2");
    QCOMPARE(notificationData.title, QStringLiteral("2 message(s) from ") + isolated("groupName"));
    QCOMPARE(notificationData.message, QStringLiteral("test2"));
}

void TestNotificationGenerator::testMultipleGroupMessages()
{
    Group g(0, GroupId(0), "groupName", false, "selfName", *groupQuery, *coreIdHandler, *friendList);

    auto sender = groupQuery->getGroupPeerPk(0, 0);
    g.updateUsername(sender, "Sender");

    auto sender2 = groupQuery->getGroupPeerPk(0, 1);
    g.updateUsername(sender2, "Second sender");

    notificationGenerator->groupMessageNotification(&g, sender, "test1");

    auto notificationData = notificationGenerator->groupMessageNotification(&g, sender2, "test2");
    QCOMPARE(notificationData.title, QStringLiteral("2 message(s) from ") + isolated("groupName"));
    QCOMPARE(notificationData.message, isolated("Second sender") + QStringLiteral(": test2"));
}

void TestNotificationGenerator::testMultipleFriendSourceMessages()
{
    Friend f(0, ToxPk());
    f.setName("Amina");

    Friend f2(1, ToxPk());
    f2.setName("Yusuf");

    notificationGenerator->friendMessageNotification(&f, "test1");
    auto notificationData = notificationGenerator->friendMessageNotification(&f2, "test2");

    QCOMPARE(notificationData.title, QStringLiteral("2 new message(s)"));
    QCOMPARE(notificationData.message, isolated("Amina") + QStringLiteral(", ") + isolated("Yusuf"));
}

void TestNotificationGenerator::testMultipleGroupSourceMessages()
{
    Group g(0, GroupId(QByteArray(32, 0)), "groupName", false, "selfName", *groupQuery, *coreIdHandler, *friendList);
    Group g2(1, GroupId(QByteArray(32, 1)), "groupName2", false, "selfName", *groupQuery, *coreIdHandler, *friendList);

    auto sender = groupQuery->getGroupPeerPk(0, 0);
    g.updateUsername(sender, "Sender");

    notificationGenerator->groupMessageNotification(&g, sender, "test1");
    auto notificationData = notificationGenerator->groupMessageNotification(&g2, sender, "test1");

    QCOMPARE(notificationData.title, QStringLiteral("2 new message(s)"));
    QCOMPARE(notificationData.message, isolated("groupName") + QStringLiteral(", ") + isolated("groupName2"));
}

void TestNotificationGenerator::testMixedSourceMessages()
{
    Friend f(0, ToxPk());
    f.setName("friend");

    Group g(0, GroupId(QByteArray(32, 0)), "group", false, "selfName", *groupQuery, *coreIdHandler, *friendList);

    auto sender = groupQuery->getGroupPeerPk(0, 0);
    g.updateUsername(sender, "Sender");

    notificationGenerator->friendMessageNotification(&f, "test1");
    auto notificationData = notificationGenerator->groupMessageNotification(&g, sender, "test2");

    QCOMPARE(notificationData.title, QStringLiteral("2 new message(s)"));
    QCOMPARE(notificationData.message, isolated("friend") + QStringLiteral(", ") + isolated("group"));

    notificationData = notificationGenerator->fileTransferNotification(&f, "file", 0);
    QCOMPARE(notificationData.title, QStringLiteral("3 new message(s)"));
    QCOMPARE(notificationData.message, isolated("friend") + QStringLiteral(", ") + isolated("group"));
}

void TestNotificationGenerator::testFileTransfer()
{
    Friend f(0, ToxPk());
    f.setName("friend");

    auto notificationData = notificationGenerator->fileTransferNotification(&f, "file", 5 * 1024 * 1024 /* 5MB */);

    QCOMPARE(notificationData.title, QStringLiteral("friend"));
    // 5 MiB is 5 242 880 bytes: 5.2 MB, counted in thousands as on the phones.
    QCOMPARE(notificationData.message, QStringLiteral("File: ") + isolated("file") + QStringLiteral(" (5.2 MB)"));
}

void TestNotificationGenerator::testFileTransferAfterMessage()
{
    Friend f(0, ToxPk());
    f.setName("friend");

    notificationGenerator->friendMessageNotification(&f, "test1");
    auto notificationData = notificationGenerator->fileTransferNotification(&f, "file", 5 * 1024 * 1024 /* 5MB */);

    QCOMPARE(notificationData.title, QStringLiteral("2 message(s) from ") + isolated("friend"));
    QCOMPARE(notificationData.message, QStringLiteral("File: ") + isolated("file"));
}

void TestNotificationGenerator::testVoiceNoteTransfer()
{
    Friend f(0, ToxPk());
    f.setName("friend");

    // A voice note says what it is, as the phones say it, not the name of its file.
    auto notificationData = notificationGenerator->fileTransferNotification(
        &f, QStringLiteral("voice_F5CD3544.file.m4a"), 43000);
    QCOMPARE(notificationData.title, QStringLiteral("friend"));
    QCOMPARE(notificationData.message, QStringLiteral("Voice message (43 KB)"));

    notificationData = notificationGenerator->fileTransferNotification(
        &f, QStringLiteral("voice_F5CD3545.file.m4a"), 43000);
    QCOMPARE(notificationData.message, QStringLiteral("Voice message"));
}

void TestNotificationGenerator::testGroupInvitation()
{
    Friend f(0, ToxPk());
    f.setName("friend");

    auto notificationData = notificationGenerator->groupInvitationNotification(&f);

    QCOMPARE(notificationData.title, QStringLiteral("friend"));
    QCOMPARE(notificationData.message, QStringLiteral("Invites you to a group"));

    notificationData = notificationGenerator->groupInvitationNotification(&f, "Book club");
    QCOMPARE(notificationData.title, QStringLiteral("friend"));
    QCOMPARE(notificationData.message, QStringLiteral("Invites you to the group ") + isolated("Book club"));
}

void TestNotificationGenerator::testGroupInviteUncounted()
{
    Friend f(0, ToxPk());
    f.setName("friend");

    notificationGenerator->friendMessageNotification(&f, "test");
    notificationGenerator->groupInvitationNotification(&f);
    auto notificationData = notificationGenerator->friendMessageNotification(&f, "test2");

    QCOMPARE(notificationData.title, QStringLiteral("2 message(s) from ") + isolated("friend"));
    QVERIFY(notificationData.message == "test2");
}

void TestNotificationGenerator::testFriendRequest()
{
    ToxPk sender(QByteArray(32, 0));

    auto notificationData = notificationGenerator->friendRequestNotification(sender, "request");

    QCOMPARE(notificationData.title, QStringLiteral("Incoming request"));
    QCOMPARE(notificationData.message, QStringLiteral("request"));
    QVERIFY(!notificationData.title.contains(sender.toString()));
}

void TestNotificationGenerator::testFriendRequestUncounted()
{
    Friend f(0, ToxPk());
    f.setName("friend");
    ToxPk sender(QByteArray(32, 0));

    notificationGenerator->friendMessageNotification(&f, "test");
    notificationGenerator->friendRequestNotification(sender, "request");
    auto notificationData = notificationGenerator->friendMessageNotification(&f, "test2");

    QCOMPARE(notificationData.title, QStringLiteral("2 message(s) from ") + isolated("friend"));
    QVERIFY(notificationData.message == "test2");
}

void TestNotificationGenerator::testSimpleFriendMessage()
{
    Friend f(0, ToxPk());
    f.setName("friend");

    notificationSettings->moveFromHide();

    auto notificationData = notificationGenerator->friendMessageNotification(&f, "test");

    QVERIFY(notificationData.title == "New message");
    QVERIFY(notificationData.message == "");
}

void TestNotificationGenerator::testSimpleFileTransfer()
{
    Friend f(0, ToxPk());
    f.setName("friend");

    notificationSettings->moveFromHide();

    auto notificationData = notificationGenerator->fileTransferNotification(&f, "file", 0);

    QCOMPARE(notificationData.title, QStringLiteral("Incoming file"));
    QVERIFY(notificationData.message == "");
}

void TestNotificationGenerator::testSimpleGroupMessage()
{
    Group g(0, GroupId(0), "groupName", false, "selfName", *groupQuery, *coreIdHandler, *friendList);
    auto sender = groupQuery->getGroupPeerPk(0, 0);
    g.updateUsername(sender, "Sender");

    notificationSettings->moveFromHide();

    auto notificationData = notificationGenerator->groupMessageNotification(&g, sender, "test");
    QVERIFY(notificationData.title == "New group message");
    QVERIFY(notificationData.message == "");
}

void TestNotificationGenerator::testSimpleFriendRequest()
{
    ToxPk sender(QByteArray(32, 0));

    notificationSettings->moveFromHide();

    auto notificationData = notificationGenerator->friendRequestNotification(sender, "request");

    QCOMPARE(notificationData.title, QStringLiteral("Incoming request"));
    QVERIFY(notificationData.message == "");
}

void TestNotificationGenerator::testSimpleGroupInvite()
{
    Friend f(0, ToxPk());
    f.setName("friend");

    notificationSettings->moveFromHide();
    auto notificationData = notificationGenerator->groupInvitationNotification(&f, "Book club");

    // With message text off the group's name stays out too: only that an invitation came.
    QCOMPARE(notificationData.title, QStringLiteral("Group invitation"));
    QVERIFY(notificationData.message == "");
}

void TestNotificationGenerator::testSimpleMessageToggle()
{
    Friend f(0, ToxPk());
    f.setName("friend");

    notificationSettings->moveFromHide();

    notificationGenerator->friendMessageNotification(&f, "test");

    notificationSettings->setNotifyLevel(Air::Notify::Level::Normal);

    auto notificationData = notificationGenerator->friendMessageNotification(&f, "test2");

    QCOMPARE(notificationData.title, QStringLiteral("2 message(s) from ") + isolated("friend"));
    QVERIFY(notificationData.message == "test2");
}

/**
 * KHANDAQ (0.2.64): a video and a photo say what they are, as a voice note does, by the extension
 * of the push previews of the phones; any other file keeps its name.
 */
void TestNotificationGenerator::testVideoAndPhotoTransfer()
{
    Friend f(0, ToxPk());
    f.setName("friend");

    auto notificationData = notificationGenerator->fileTransferNotification(
        &f, QStringLiteral("clip.MP4"), 5 * 1024 * 1024);
    QCOMPARE(notificationData.title, QStringLiteral("friend"));
    QCOMPARE(notificationData.message, QStringLiteral("Video (5.2 MB)"));

    notificationData = notificationGenerator->fileTransferNotification(
        &f, QStringLiteral("IMG_0042.heic"), 1100000);
    QCOMPARE(notificationData.message, QStringLiteral("Photo"));

    notificationGenerator->onNotificationActivated();
    notificationData = notificationGenerator->fileTransferNotification(
        &f, QStringLiteral("IMG_0042.jpeg"), 1100000);
    QCOMPARE(notificationData.message, QStringLiteral("Photo (1.1 MB)"));

    QCOMPARE(AirStrings::fileKindWords(QStringLiteral("trip.webm")), QStringLiteral("Video"));
    QCOMPARE(AirStrings::fileKindWords(QStringLiteral("voice_F5CD3544.file.m4a")),
             QStringLiteral("Voice message"));
    QVERIFY(AirStrings::fileKindWords(QStringLiteral("plan.pdf")).isEmpty());
}

/** KHANDAQ (0.2.64): the contact, then what they reacted with and to what of ours. */
void TestNotificationGenerator::testFriendReaction()
{
    Friend f(0, ToxPk());
    f.setName("friend");

    const QString words = AirStrings::reactionWords(
        QStringLiteral("❤️"), Air::MessageEffect::Anchor::Text, QStringLiteral("See you at five"));
    QCOMPARE(words, QStringLiteral("Reacted ❤️ to “\u2068See you at five\u2069”"));
    auto notificationData = notificationGenerator->friendReactionNotification(&f, words);
    QCOMPARE(notificationData.title, QStringLiteral("friend"));
    QCOMPARE(notificationData.message, words);
}

/** KHANDAQ (0.2.64): the group, then who reacted and the words, as a message of a group. */
void TestNotificationGenerator::testGroupReaction()
{
    Group g(0, GroupId(0), "groupName", false, "selfName", *groupQuery, *coreIdHandler,
            *friendList);
    // A member other than us: the mocks give us the key of peer 0, which shows our own name.
    auto sender = groupQuery->getGroupPeerPk(0, 1);
    g.updateUsername(sender, "Sender");

    const QString words = AirStrings::reactionWords(
        QStringLiteral("👍"), Air::MessageEffect::Anchor::File, QStringLiteral("IMG_0042.HEIC"));
    QCOMPARE(words, QStringLiteral("Reacted 👍 to your photo"));
    auto notificationData = notificationGenerator->groupReactionNotification(&g, sender, words);
    QCOMPARE(notificationData.title, QStringLiteral("groupName"));
    QCOMPARE(notificationData.message, isolated("Sender") + QStringLiteral(": Reacted 👍 to your photo"));

    // A member the group has no name for: the words alone.
    notificationData =
        notificationGenerator->groupReactionNotification(&g, ToxPk(QByteArray(32, '\x7f')), words);
    QCOMPARE(notificationData.title, QStringLiteral("groupName"));
    QCOMPARE(notificationData.message, words);
}

/** KHANDAQ (0.2.64): a reaction is no message: it neither counts nor takes the count. */
void TestNotificationGenerator::testReactionUncounted()
{
    Friend f(0, ToxPk());
    f.setName("friend");
    Group g(0, GroupId(0), "groupName", false, "selfName", *groupQuery, *coreIdHandler,
            *friendList);
    auto sender = groupQuery->getGroupPeerPk(0, 0);
    g.updateUsername(sender, "Sender");
    const QString words = QStringLiteral("Reacted 👍 to your file");

    notificationGenerator->friendMessageNotification(&f, "test");
    auto notificationData = notificationGenerator->friendReactionNotification(&f, words);
    QCOMPARE(notificationData.title, QStringLiteral("friend"));
    notificationData = notificationGenerator->groupReactionNotification(&g, sender, words);
    QCOMPARE(notificationData.title, QStringLiteral("groupName"));

    notificationData = notificationGenerator->friendMessageNotification(&f, "test2");
    QCOMPARE(notificationData.title, QStringLiteral("2 message(s) from ") + isolated("friend"));
    QCOMPARE(notificationData.message, QStringLiteral("test2"));
}

/** KHANDAQ (0.2.64): with message text off only that a reaction came, from nobody. */
void TestNotificationGenerator::testSimpleReaction()
{
    Friend f(0, ToxPk());
    f.setName("friend");
    Group g(0, GroupId(0), "groupName", false, "selfName", *groupQuery, *coreIdHandler,
            *friendList);
    auto sender = groupQuery->getGroupPeerPk(0, 0);
    g.updateUsername(sender, "Sender");
    const QString words = QStringLiteral("Reacted 👍 to “secret”");

    notificationSettings->moveFromHide();

    auto notificationData = notificationGenerator->friendReactionNotification(&f, words);
    QCOMPARE(notificationData.title, QStringLiteral("New reaction"));
    QVERIFY(notificationData.message.isEmpty());
    QVERIFY(notificationData.pixmap.isNull());
    notificationData = notificationGenerator->groupReactionNotification(&g, sender, words);
    QCOMPARE(notificationData.title, QStringLiteral("New reaction"));
    QVERIFY(notificationData.message.isEmpty());
}

/**
 * KHANDAQ (0.2.64): the words of a reaction by docs/PUSH_PREVIEWS.md: the first 80 characters of
 * our text as a person counts them, nothing added, or what our file is.
 */
void TestNotificationGenerator::testReactionWords()
{
    using Anchor = Air::MessageEffect::Anchor;
    const QString heart = QStringLiteral("❤️");
    // The quote stands isolated in our words (UX-1).
    const QString open = QStringLiteral("Reacted ❤️ to “\u2068");
    const QString close = QStringLiteral("\u2069”");
    const QString a79(79, QLatin1Char('a'));

    // Eighty characters and no more: a flag, or a letter with its mark, is one and stays whole.
    const QString flag = QStringLiteral("🇸🇦");
    QCOMPARE(AirStrings::reactionWords(heart, Anchor::Text, a79 + flag + QStringLiteral("bc")),
             open + a79 + flag + close);
    const QString accented = QStringLiteral("é");
    QCOMPARE(AirStrings::reactionWords(heart, Anchor::Text, a79 + accented + QStringLiteral("z")),
             open + a79 + accented + close);
    QCOMPARE(AirStrings::reactionWords(heart, Anchor::Text, a79 + QStringLiteral("b")),
             open + a79 + QStringLiteral("b") + close);
    QCOMPARE(AirStrings::reactionWords(heart, Anchor::Text, QStringLiteral("  See you  ")),
             open + QStringLiteral("See you") + close);

    // A reply says its own words, not the quote; a form this build cannot read, none at all.
    QCOMPARE(AirStrings::reactionWords(
                 heart, Anchor::Text,
                 QStringLiteral("[KQ|42|ABCDEF12|1700000000000|Amina]\nquote\n[KQ/end]\nСалам")),
             open + QStringLiteral("Салам") + close);
    for (const QString& wordless :
         {QString(), QStringLiteral("   "), QStringLiteral("[KQ|poll|1|2|3]"),
          QStringLiteral("[KQ|7|AB|1|Yusuf]\nquoted only")}) {
        QCOMPARE(AirStrings::reactionWords(heart, Anchor::Text, wordless),
                 QStringLiteral("Reacted ❤️ to your message"));
    }

    QCOMPARE(AirStrings::reactionWords(heart, Anchor::File, QStringLiteral("voice_3F9A.file.m4a")),
             QStringLiteral("Reacted ❤️ to your voice message"));
    QCOMPARE(AirStrings::reactionWords(heart, Anchor::File, QStringLiteral("clip.MOV")),
             QStringLiteral("Reacted ❤️ to your video"));
    QCOMPARE(AirStrings::reactionWords(heart, Anchor::File, QStringLiteral("IMG_1.webp")),
             QStringLiteral("Reacted ❤️ to your photo"));
    QCOMPARE(AirStrings::reactionWords(heart, Anchor::File, QStringLiteral("plan.pdf")),
             QStringLiteral("Reacted ❤️ to your file"));

    // What the emoji or the text holds is never read as an argument.
    QCOMPARE(AirStrings::reactionWords(QStringLiteral("%2"), Anchor::Text, QStringLiteral("hi %1")),
             QStringLiteral("Reacted %2 to “\u2068hi %1\u2069”"));
}

/** KHANDAQ (0.2.64): the same words in Russian, as the spec gives them. */
void TestNotificationGenerator::testReactionInRussian()
{
    using Anchor = Air::MessageEffect::Anchor;
    Q_INIT_RESOURCE(translations);
    QTranslator translator;
    QVERIFY(translator.load(QStringLiteral("ru"), QStringLiteral(":translations/")));
    QCoreApplication::installTranslator(&translator);
    const QString heart = QStringLiteral("❤️");

    QCOMPARE(AirStrings::reactionWords(heart, Anchor::Text, QStringLiteral("Салам")),
             QStringLiteral("Реакция ❤️ на «\u2068Салам\u2069»"));
    QCOMPARE(AirStrings::reactionWords(heart, Anchor::File, QStringLiteral("voice_3F9A.file.m4a")),
             QStringLiteral("Реакция ❤️ на ваше голосовое сообщение"));
    QCOMPARE(AirStrings::reactionWords(heart, Anchor::File, QStringLiteral("clip.mp4")),
             QStringLiteral("Реакция ❤️ на ваше видео"));
    QCOMPARE(AirStrings::reactionWords(heart, Anchor::File, QStringLiteral("IMG_1.png")),
             QStringLiteral("Реакция ❤️ на ваше фото"));
    QCOMPARE(AirStrings::reactionWords(heart, Anchor::File, QStringLiteral("plan.pdf")),
             QStringLiteral("Реакция ❤️ на ваш файл"));
    QCOMPARE(AirStrings::reactionWords(heart, Anchor::Text, QString()),
             QStringLiteral("Реакция ❤️ на ваше сообщение"));
    QCOMPARE(AirStrings::fileKindWords(QStringLiteral("clip.mp4")), QStringLiteral("Видео"));
    QCOMPARE(AirStrings::fileKindWords(QStringLiteral("IMG_1.png")), QStringLiteral("Фото"));

    Friend f(0, ToxPk());
    f.setName("friend");
    notificationSettings->moveFromHide();
    QCOMPARE(notificationGenerator->friendReactionNotification(&f, heart).title,
             QStringLiteral("Новая реакция"));

    QCoreApplication::removeTranslator(&translator);
}

/**
 * KHANDAQ (task 18, D6; docs/DESIGN-spaces.md 9.2): No text names the contact or the group and says only what
 * came; with several chats their names, as the counts say them.
 */
void TestNotificationGenerator::testNoTextNamesWhoWithoutTheWords()
{
    notificationSettings->setNotifyLevel(Air::Notify::Level::NoText);
    Friend f(0, ToxPk());
    f.setName("friend");
    Group g(0, GroupId(0), "groupName", false, "selfName", *groupQuery, *coreIdHandler, *friendList);
    auto sender = groupQuery->getGroupPeerPk(0, 1);
    g.updateUsername(sender, "Sender");

    auto data = notificationGenerator->friendMessageNotification(&f, "secret");
    QCOMPARE(data.title, QStringLiteral("friend"));
    QCOMPARE(data.message, QStringLiteral("New message"));
    data = notificationGenerator->friendReactionNotification(&f, QStringLiteral("Reacted to secret"));
    QCOMPARE(data.title, QStringLiteral("friend"));
    QCOMPARE(data.message, QStringLiteral("New reaction"));
    data = notificationGenerator->groupReactionNotification(&g, sender, QStringLiteral("Reacted to secret"));
    QCOMPARE(data.title, QStringLiteral("groupName"));
    QCOMPARE(data.message, QStringLiteral("New reaction"));

    notificationGenerator->onNotificationActivated();
    data = notificationGenerator->fileTransferNotification(&f, "plan.pdf", 10);
    QCOMPARE(data.title, QStringLiteral("friend"));
    QCOMPARE(data.message, QStringLiteral("Incoming file"));

    notificationGenerator->onNotificationActivated();
    data = notificationGenerator->groupMessageNotification(&g, sender, "secret");
    QCOMPARE(data.title, QStringLiteral("groupName"));
    QCOMPARE(data.message, QStringLiteral("New message"));
    data = notificationGenerator->groupMessageNotification(&g, sender, "File: plan.pdf", true);
    QCOMPARE(data.message, QStringLiteral("Incoming file"));

    // Two chats: their names, never the words.
    data = notificationGenerator->friendMessageNotification(&f, "secret");
    QVERIFY(!data.message.contains(QStringLiteral("secret")));
    QVERIFY(data.message.contains(QStringLiteral("friend")));
    QVERIFY(data.message.contains(QStringLiteral("groupName")));
}

/**
 * KHANDAQ (task 18, D6): No sender name says the words under "Khandaq", without the contact, the group, the author
 * or the counts.
 */
void TestNotificationGenerator::testNoSenderShowsTheWordsAlone()
{
    notificationSettings->setNotifyLevel(Air::Notify::Level::NoSender);
    Friend f(0, ToxPk());
    f.setName("friend");
    Group g(0, GroupId(0), "groupName", false, "selfName", *groupQuery, *coreIdHandler, *friendList);
    auto sender = groupQuery->getGroupPeerPk(0, 1);
    g.updateUsername(sender, "Sender");

    auto data = notificationGenerator->friendMessageNotification(&f, "See you at five");
    QCOMPARE(data.title, QStringLiteral("Khandaq"));
    QCOMPARE(data.message, QStringLiteral("See you at five"));
    data = notificationGenerator->friendMessageNotification(&f, "Bring the book");
    QCOMPARE(data.title, QStringLiteral("Khandaq"));
    QCOMPARE(data.message, QStringLiteral("Bring the book"));
    data = notificationGenerator->groupMessageNotification(&g, sender, "Hello all");
    QCOMPARE(data.title, QStringLiteral("Khandaq"));
    QCOMPARE(data.message, QStringLiteral("Hello all"));
    data = notificationGenerator->fileTransferNotification(&f, "clip.mp4", 0);
    QCOMPARE(data.title, QStringLiteral("Khandaq"));
    QVERIFY(data.message.startsWith(QStringLiteral("Video")));
    data = notificationGenerator->friendReactionNotification(&f, QStringLiteral("Reacted to a photo"));
    QCOMPARE(data.title, QStringLiteral("Khandaq"));
    QCOMPARE(data.message, QStringLiteral("Reacted to a photo"));
    data = notificationGenerator->groupReactionNotification(&g, sender, QStringLiteral("Reacted to a photo"));
    QCOMPARE(data.title, QStringLiteral("Khandaq"));
    QCOMPARE(data.message, QStringLiteral("Reacted to a photo"));
    QVERIFY(data.pixmap.isNull());
}

/** KHANDAQ (task 18, D6): a call says "Incoming call" and is no message the counts take in. */
void TestNotificationGenerator::testACallSaysItAtEveryLevel()
{
    Friend f(0, ToxPk());
    f.setName("friend");

    auto data = notificationGenerator->callNotification(&f);
    QCOMPARE(data.title, QStringLiteral("friend"));
    QCOMPARE(data.message, QStringLiteral("Incoming call"));
    data = notificationGenerator->friendMessageNotification(&f, "test");
    QCOMPARE(data.title, QStringLiteral("friend"));

    notificationSettings->setNotifyLevel(Air::Notify::Level::NoText);
    data = notificationGenerator->callNotification(&f);
    QCOMPARE(data.title, QStringLiteral("friend"));
    QCOMPARE(data.message, QStringLiteral("Incoming call"));

    notificationSettings->setNotifyLevel(Air::Notify::Level::NoSender);
    data = notificationGenerator->callNotification(&f);
    QCOMPARE(data.title, QStringLiteral("Khandaq"));
    QCOMPARE(data.message, QStringLiteral("Incoming call"));

    notificationSettings->moveFromHide();
    data = notificationGenerator->callNotification(&f);
    QCOMPARE(data.title, QStringLiteral("Incoming call"));
    QVERIFY(data.message.isEmpty());
}

/**
 * KHANDAQ (task 18, D6): a request names nobody, so No sender name shows its words and No text only that it came;
 * an invitation has no text, so No text shows it whole and No sender name names neither who nor the group.
 */
void TestNotificationGenerator::testRequestsAndInvitationsByLevel()
{
    ToxPk key(QByteArray(32, 0));
    Friend f(0, ToxPk());
    f.setName("friend");

    notificationSettings->setNotifyLevel(Air::Notify::Level::NoText);
    auto data = notificationGenerator->friendRequestNotification(key, "Hi, it is Maryam");
    QCOMPARE(data.title, QStringLiteral("Incoming request"));
    QVERIFY(data.message.isEmpty());
    data = notificationGenerator->groupInvitationNotification(&f, "Book club");
    QCOMPARE(data.title, QStringLiteral("friend"));
    QVERIFY(data.message.contains(QStringLiteral("Book club")));

    notificationSettings->setNotifyLevel(Air::Notify::Level::NoSender);
    data = notificationGenerator->friendRequestNotification(key, "Hi, it is Maryam");
    QCOMPARE(data.title, QStringLiteral("Incoming request"));
    QCOMPARE(data.message, QStringLiteral("Hi, it is Maryam"));
    data = notificationGenerator->groupInvitationNotification(&f, "Book club");
    QCOMPARE(data.title, QStringLiteral("Khandaq"));
    QCOMPARE(data.message, QStringLiteral("Invites you to a group"));
}

/**
 * KHANDAQ (task 18, D6; docs/DESIGN-spaces.md 9.2): moved over from Hide message text the system notification
 * names nobody, as before, at No text too; once a level is picked, the same one too, No text names who.
 */
void TestNotificationGenerator::testPickingALevelEndsTheNamelessOne()
{
    Friend f(0, ToxPk());
    f.setName("friend");
    notificationSettings->moveFromHide();
    QCOMPARE(notificationSettings->getNotifyLevel(), Air::Notify::Level::NoText);
    auto data = notificationGenerator->friendMessageNotification(&f, "secret");
    QCOMPARE(data.title, QStringLiteral("New message"));
    QVERIFY(data.message.isEmpty());

    notificationSettings->setNotifyLevel(Air::Notify::Level::NoText);
    QVERIFY(!notificationSettings->getNotifyNameless());
    notificationGenerator->onNotificationActivated();
    data = notificationGenerator->friendMessageNotification(&f, "secret");
    QCOMPARE(data.title, QStringLiteral("friend"));
    QCOMPARE(data.message, QStringLiteral("New message"));
}

QTEST_GUILESS_MAIN(TestNotificationGenerator)
#include "notificationgenerator_test.moc"
