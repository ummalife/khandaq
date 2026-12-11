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

/*
 * KHANDAQ (GRP-08, GRP-09, 10.12.2026): the cases of docs/DESIGN-group-mentions-hidden.md
 * (tools/groups/attention_vectors.json) against the desktop's rules.
 *
 * "arrival": what Air::GroupAttention says of what comes to a group, through the sounds
 * (Air::Sounds::soundFor) as the group paths of Widget put them together; the files by the rule of
 * Khandaq Community and of a hidden member (Widget::onGroupFileReceived, Core::hidesGroupMember).
 * The desktop has no count on its icon: its tray and taskbar mark comes with a notification only
 * (rule 2.8), so "badge" is checked as that mark.
 *
 * "log": a group as this device keeps it, through GroupMessageDispatcher, ChatHistory (what the log
 * shows, the reactions it shows, the row's last line as AirSource::read reads it), ChatBadgeBook
 * (the @ marks) and the count of the row as Widget keeps it (Air::GroupAttention for what comes,
 * ChatHistory::unreadOf for a hide), with the members hidden in Settings.
 *
 * "preview", "sender" and "wakes": the phones'. The desktop has no push: it sends no preview and
 * takes part in no 190/03 set (docs/PUSH_PREVIEWS.md).
 */

#include "src/core/groupid.h"
#include "src/core/icoregroupmessagesender.h"
#include "src/core/toxfile.h"
#include "src/core/toxpk.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/airgroupattention.h"
#include "src/model/air/airlargefiles.h"
#include "src/model/air/airlocalstore.h"
#include "src/model/air/airmention.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airsounds.h"
#include "src/model/chatbadgebook.h"
#include "src/model/chathistory.h"
#include "src/model/group.h"
#include "src/model/groupmessagedispatcher.h"
#include "src/model/message.h"
#include "src/persistence/db/rawdatabase.h"
#include "src/persistence/history.h"
#include "src/persistence/settings.h"
#include "src/widget/tool/imessageboxmanager.h"

#include "mock/mockcoreidhandler.h"
#include "mock/mockgroupquery.h"

#include <QApplication>
#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QTemporaryDir>
#include <QTemporaryFile>
#include <QtTest/QtTest>

#include <tox/tox.h>

#include <algorithm>
#include <map>
#include <memory>
#include <tuple>

namespace {

using Attention = Air::GroupAttention::Attention;
using Arrival = Air::GroupAttention::Arrival;
using Kind = Air::GroupAttention::Kind;

const GroupId family{QByteArray(GroupId::size, 'g')};
/** The key the group knows us by. */
const ToxPk groupSelf{QByteArray(ToxPk::size, 's')};
constexpr qint64 now = 1800000000;

QJsonObject readVectors()
{
    // Where the repository is not next to the build (a test copied to another computer), the
    // environment names the file.
    const QString elsewhere = qEnvironmentVariable("KHANDAQ_ATTENTION_VECTORS");
    QFile file(elsewhere.isEmpty() ? QStringLiteral(KHANDAQ_ATTENTION_VECTORS) : elsewhere);
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

QJsonArray casesOf(const QString& part)
{
    return readVectors().value(QStringLiteral("cases")).toObject().value(part).toArray();
}

Kind kindOf(const QString& name)
{
    if (name == QLatin1String("file")) {
        return Kind::File;
    }
    if (name == QLatin1String("private")) {
        return Kind::Private;
    }
    if (name == QLatin1String("reactionToOurs")) {
        return Kind::ReactionToOurs;
    }
    return Kind::Text;
}

/** What one arrival comes to on the desktop, in the words of the vectors. */
struct Outcome
{
    bool shown = false;
    bool unread = false;
    bool mentionMark = false;
    QString alert = QStringLiteral("none");
    bool trayMark = false;
    bool byItself = false;
};

Outcome arrivalOnTheDesktop(const QJsonObject& event)
{
    Arrival arrival;
    arrival.kind = kindOf(event.value(QStringLiteral("kind")).toString());
    arrival.mentionsUs = event.value(QStringLiteral("mentionsUs")).toBool() && arrival.kind == Kind::Text;
    arrival.mentionsOnly = event.value(QStringLiteral("mentionsOnly")).toBool();
    arrival.hidden = event.value(QStringLiteral("hidden")).toBool();
    const bool notifications = event.value(QStringLiteral("notifications")).toBool(true);
    const QString muted = event.value(QStringLiteral("muted")).toString(QStringLiteral("no"));
    const bool community = event.value(QStringLiteral("community")).toBool();
    const bool onScreen = event.value(QStringLiteral("onScreen")).toBool();
    const Attention attention = Air::GroupAttention::attentionOf(arrival);

    Outcome outcome;
    // ChatHistory::isShown: what a hidden member sends is kept, and not shown.
    outcome.shown = !arrival.hidden;
    // Widget::leaveGroupFileForTap and Core: a small file under the default choice comes by
    // itself, unless it is Khandaq Community's or a hidden member's (Core::groupFileComesByItself).
    outcome.byItself = !arrival.hidden
                       && Air::LargeFiles::computerAutoDownload(
                              Air::AttachmentMode::Small, Air::smallAttachmentDefault, 1024, false,
                              community)
                              == Air::LargeFiles::AutoDownload::Auto;
    if (!attention.counts) {
        return outcome;
    }
    // As Widget::newGroupMessageAlert and newMessageAlert put the facts together.
    Air::Sounds::Facts facts;
    facts.event = Air::Sounds::Event::Arrived;
    facts.kind = arrival.kind == Kind::ReactionToOurs ? Air::Sounds::Kind::Reaction
                                                       : Air::Sounds::Kind::Message;
    facts.now = now;
    facts.mutedUntil = muted == QLatin1String("no")     ? 0
                       : muted == QLatin1String("time") ? now + 3600
                                                        : Air::Sounds::mutedForever;
    facts.mentioned = arrival.mentionsUs;
    facts.community = community;
    facts.inFront = onScreen;
    facts.notified = attention.notifies;
    facts.notifyOn = notifications;
    const bool mutedChat = muted != QLatin1String("no");
    // Widget::onGroupPrivateMessageReceived and groupReactionAlert: a mute keeps them quiet, a
    // mention or not; the private message counts all the same.
    if (arrival.kind == Kind::Private && mutedChat) {
        outcome.unread = !onScreen;
        return outcome;
    }
    if (arrival.kind == Kind::ReactionToOurs && mutedChat) {
        return outcome;
    }
    const Air::Sounds::Decision decision = Air::Sounds::soundFor(facts);
    if (onScreen) {
        // Read where it lands: message_in, or nothing.
        outcome.alert = decision.sound == Air::Sounds::Sound::MessageIn ? QStringLiteral("messageIn")
                                                                        : QStringLiteral("none");
        return outcome;
    }
    outcome.unread = arrival.kind != Kind::ReactionToOurs;
    outcome.mentionMark = outcome.unread && arrival.mentionsUs;
    // Widget::showSystemNotification and newMessageAlert: with Notify about new messages on.
    if (decision.show && notifications) {
        outcome.alert = QStringLiteral("notification");
        outcome.trayMark = true;
    }
    return outcome;
}

/** A group that takes every text at once; the receipts are counted. */
class TakingGroupSender : public ICoreGroupMessageSender
{
public:
    SendResult sendGroupAction(int groupId, const QString& message, uint32_t& wireId) override
    {
        return sendGroupMessage(groupId, message, wireId);
    }
    SendResult sendGroupMessage(int groupId, const QString& message, uint32_t& wireId) override
    {
        std::ignore = groupId;
        std::ignore = message;
        wireId = ++lastWireId;
        return SendResult::Sent;
    }
    void sendGroupDeliveryReceipt(int groupId, const ToxPk& author, uint32_t messageId) override
    {
        std::ignore = groupId;
        receipts.append(qMakePair(author, messageId));
    }
    ToxPk getGroupSelfPublicKey(int groupId) const override
    {
        std::ignore = groupId;
        return groupSelf;
    }
    QVector<QPair<ToxPk, uint32_t>> receipts;

private:
    uint32_t lastWireId = 0x7000;
};

class SilentMessageBoxes : public IMessageBoxManager
{
public:
    void showInfo(const QString&, const QString&) override {}
    void showWarning(const QString&, const QString&) override {}
    void showError(const QString&, const QString&) override {}
    bool askQuestion(const QString&, const QString&, bool defaultAns = false, bool = true,
                     bool = true) override
    {
        return defaultAns;
    }
    bool askQuestion(const QString&, const QString&, const QString&, const QString&,
                     bool defaultAns = false, bool = true) override
    {
        return defaultAns;
    }
    void confirmExecutableOpen(const QFileInfo&) override {}
};

/** Reactions [message, member, emoji] in one order, whatever order they came in. */
QJsonArray sortedReactions(const QJsonArray& reactions)
{
    QVector<QJsonArray> list;
    for (const QJsonValue& reaction : reactions) {
        list.append(reaction.toArray());
    }
    const auto keyOf = [](const QJsonArray& reaction) {
        return reaction.at(0).toString() + QLatin1Char('|') + reaction.at(1).toString()
               + QLatin1Char('|') + reaction.at(2).toString();
    };
    std::sort(list.begin(), list.end(), [&keyOf](const QJsonArray& a, const QJsonArray& b) {
        return keyOf(a) < keyOf(b);
    });
    QJsonArray sorted;
    for (const QJsonArray& reaction : list) {
        sorted.append(reaction);
    }
    return sorted;
}

/** One group of a "log" case: its conversation, its marks and its count, as this device keeps them. */
class KeptGroup
{
public:
    KeptGroup(Settings& settings_, IMessageBoxManager& boxes)
        : settings(settings_)
    {
        file.open();
        file.close();
        database = std::make_shared<RawDatabase>(file.fileName(), QString(), QByteArray());
        history = std::make_shared<History>(database, settings, boxes);
        group.reset(new Group(0, family, QStringLiteral("Family"), false, QStringLiteral("me"),
                              groupQuery, idHandler, friendList));
        params.reset(new MessageProcessor::SharedParams(tox_max_message_length(),
                                                        10 * 1024 * 1024));
        dispatcher.reset(
            new GroupMessageDispatcher(*group, MessageProcessor(*params), idHandler, sender));
        chatHistory.reset(new ChatHistory(*group, history.get(), idHandler, settings, *dispatcher,
                                          friendList, groupList));
        book.reset(new ChatBadgeBook(history.get()));
        chatHistory->setBadgeBook(
            book.get(), [] { return groupSelf; }, [](qint64) { return true; });
        chatKey = group->getPersistentId().toString();
    }

    ~KeptGroup()
    {
        history->sync();
        chatHistory.reset();
        dispatcher.reset();
    }

    ToxPk keyOf(const QString& name) const
    {
        if (name == QLatin1String("K_ME")) {
            return idHandler.getSelfPublicKey();
        }
        // "K_B" is the member of b's, "K_C" of c's.
        return ToxPk(QByteArray(ToxPk::size, name.right(1).toLower().at(0).toLatin1()));
    }

    QString nameOf(const QString& actor) const
    {
        for (const QString& name : {QStringLiteral("K_B"), QStringLiteral("K_C")}) {
            if (Air::LocalStore::hashedKey(keyOf(name).toString()) == actor) {
                return name;
            }
        }
        return QStringLiteral("K_ME");
    }

    bool hidden(const QString& name) const
    {
        return settings.getHiddenMembers().contains(keyOf(name).toString());
    }

    /** A message comes, or is ours, as the group paths of Widget take it; counted is whether it is unread. */
    void arrive(const QJsonObject& message, bool counted)
    {
        const QString id = message.value(QStringLiteral("id")).toString();
        const QString author = message.value(QStringLiteral("author")).toString();
        const bool mentionsUs = message.value(QStringLiteral("mentionsUs")).toBool();
        Air::Mention us;
        us.key = groupSelf.toString();
        us.handle = QStringLiteral("isa");
        const QString words = mentionsUs ? Air::mentionBlock({us}) + QStringLiteral("@isa ") + id
                                         : QStringLiteral("words of ") + id;
        // An entry is known by its author and its time to the millisecond.
        QTest::qSleep(3);
        if (author == QLatin1String("K_ME")) {
            dispatcher->sendMessage(false, words);
        } else {
            dispatcher->onMessageReceived(keyOf(author), false, words, ++lastWire);
            Arrival arrival;
            arrival.kind = Kind::Text;
            arrival.mentionsUs = mentionsUs;
            arrival.hidden = hidden(author);
            if (counted && Air::GroupAttention::attentionOf(arrival).counts) {
                ++unread;
            }
        }
        const ChatLogIdx idx = chatHistory->getNextIdx() - 1;
        ids[id] = idx;
        authors[id] = author;
        if (!counted) {
            // Read where it landed: its marks are seen.
            book->seen(chatKey, {ChatBadgeBook::entryKeyOf(chatKey, chatHistory->at(idx))});
        }
    }

    void react(const QString& on, const QString& by, const QString& emoji)
    {
        const ChatLogIdx idx = ids.at(on);
        const QByteArray wireId = chatHistory->at(idx).getContentAsMessage().message.wireId;
        const QString author = authors.at(on);
        const ToxPk anchorAuthor = author == QLatin1String("K_ME") ? groupSelf : keyOf(author);
        Air::MessageEffect effect;
        const QByteArray packet =
            Air::groupReactionPacket(Air::MessageEffect::Anchor::Text, wireId,
                                     anchorAuthor.getByteArray(), ++reactionTime, emoji, true);
        QVERIFY(Air::readGroupPacket(packet, &effect));
        QVERIFY(chatHistory->applyEffect(keyOf(by), effect, groupSelf).change
                == SessionChatLog::EffectResult::Change::Reacted);
    }

    void erase(const QString& id)
    {
        Air::MessageEffect effect;
        effect.kind = Air::MessageEffect::Kind::Delete;
        effect.anchor = Air::MessageEffect::Anchor::Text;
        effect.anchorId = chatHistory->at(ids.at(id)).getContentAsMessage().message.wireId;
        QVERIFY(chatHistory->applyEffect(keyOf(authors.at(id)), effect, groupSelf).change
                == SessionChatLog::EffectResult::Change::Deleted);
    }

    /** Widget::onHiddenMembersChanged, then Settings. */
    void hide(const QString& name)
    {
        const ToxPk member = keyOf(name);
        book->dropActor(Air::LocalStore::hashedKey(member.toString()));
        unread -= chatHistory->unreadOf(member, unread);
        settings.setHiddenMembers(settings.getHiddenMembers() << member.toString());
    }

    void show(const QString& name)
    {
        QStringList keys = settings.getHiddenMembers();
        keys.removeAll(keyOf(name).toString());
        settings.setHiddenMembers(keys);
    }

    QJsonObject view() const
    {
        QJsonArray shown;
        QJsonArray mentions;
        QVector<QJsonArray> reactions;
        QJsonValue lastLine = QJsonValue::Null;
        std::map<size_t, QString> byIdx;
        for (const auto& entry : ids) {
            byIdx[entry.second.get()] = entry.first;
        }
        for (const auto& entry : byIdx) {
            const ChatLogIdx idx(entry.first);
            if (!chatHistory->isShown(idx)) {
                continue;
            }
            shown.append(entry.second);
            const ChatLogItem& item = chatHistory->at(idx);
            if (book->holdsMention(chatKey, ChatBadgeBook::entryKeyOf(chatKey, item))) {
                mentions.append(entry.second);
            }
            const Air::EntryMarks marks =
                chatHistory->shownMarks(item.getContentAsMessage().marks);
            for (const Air::Reaction& reaction : marks.reactions) {
                for (const QString& actor : reaction.actors) {
                    reactions.append(QJsonArray{entry.second, nameOf(actor), reaction.emoji});
                }
            }
        }
        // AirSource::read: the newest entry that is not gone.
        for (size_t index = chatHistory->getNextIdx().get();
             index-- > chatHistory->getFirstIdx().get();) {
            if (!chatHistory->isCancelled(ChatLogIdx(index)) && byIdx.count(index) != 0) {
                lastLine = byIdx.at(index);
                break;
            }
        }
        QJsonArray all;
        for (const QJsonArray& reaction : reactions) {
            all.append(reaction);
        }
        return QJsonObject{{QStringLiteral("shown"), shown},
                           {QStringLiteral("reactions"), sortedReactions(all)},
                           {QStringLiteral("unread"), unread},
                           {QStringLiteral("mentions"), mentions},
                           {QStringLiteral("lastLine"), lastLine}};
    }

    /** A file of member came whole, under the name fileName and the id fileId. */
    void fileOf(const QString& member, const QString& fileName, char fileId)
    {
        ToxFile entry(static_cast<uint32_t>(fileId), 0, fileName,
                      QStringLiteral("/files/") + fileName, 1234, ToxFile::RECEIVING);
        entry.resumeFileId = QByteArray(32, fileId);
        entry.status = ToxFile::INITIALIZING;
        chatHistory->onFileUpdated(keyOf(member), entry);
        entry.status = ToxFile::FINISHED;
        chatHistory->onFileUpdated(keyOf(member), entry);
        history->sync();
        QCoreApplication::processEvents();
    }

    /** The names of the files of the group as its dossier lists them, newest first, count at most. */
    QStringList files(int count) const
    {
        QStringList names;
        for (const Air::Attachment& listed :
             chatHistory->attachments(Air::AttachmentPlace(), count, true)) {
            names << listed.name;
        }
        return names;
    }

    /** The delivery receipts that went to the members. */
    int receipts() const
    {
        return sender.receipts.size();
    }

    int unread = 0;

private:
    Settings& settings;
    QTemporaryFile file;
    std::shared_ptr<RawDatabase> database;
    std::shared_ptr<History> history;
    FriendList friendList;
    GroupList groupList;
    MockGroupQuery groupQuery;
    MockCoreIdHandler idHandler;
    TakingGroupSender sender;
    std::unique_ptr<MessageProcessor::SharedParams> params;
    std::unique_ptr<Group> group;
    std::unique_ptr<GroupMessageDispatcher> dispatcher;
    std::unique_ptr<ChatHistory> chatHistory;
    std::unique_ptr<ChatBadgeBook> book;
    QString chatKey;
    std::map<QString, ChatLogIdx> ids;
    std::map<QString, QString> authors;
    uint32_t lastWire = 0x100;
    quint32 reactionTime = 1795867300;
};

} // namespace

class TestGroupAttention : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void arrival_data();
    void arrival();
    void log_data();
    void log();
    void aHiddenMembersMessageIsKeptAndConfirmed();
    void theFilesOfAHiddenMemberAreNotListed();
    void thePushCasesAreThePhones();

private:
    /**
     * The settings of the "log" cases, made by the first of them: "arrival" reads none, and runs
     * where no settings may be read (the Windows node).
     */
    Settings& profileSettings();

    SilentMessageBoxes boxes;
    std::unique_ptr<Settings> settings;
};

void TestGroupAttention::initTestCase()
{
    QVERIFY2(!readVectors().isEmpty(), KHANDAQ_ATTENTION_VECTORS);
}

Settings& TestGroupAttention::profileSettings()
{
    if (!settings) {
        settings.reset(new Settings(boxes));
        settings->setEnableLogging(true);
    }
    return *settings;
}

void TestGroupAttention::arrival_data()
{
    QTest::addColumn<QJsonObject>("event");
    QTest::addColumn<QJsonObject>("expect");
    const QJsonArray cases = casesOf(QStringLiteral("arrival"));
    QCOMPARE(cases.size(), 23);
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        QTest::newRow(qPrintable(one.value(QStringLiteral("name")).toString()))
            << one.value(QStringLiteral("event")).toObject()
            << one.value(QStringLiteral("expect")).toObject();
    }
}

void TestGroupAttention::arrival()
{
    QFETCH(QJsonObject, event);
    QFETCH(QJsonObject, expect);
    const Outcome got = arrivalOnTheDesktop(event);
    QVERIFY(expect.value(QStringLiteral("stored")).toBool());
    QCOMPARE(got.shown, expect.value(QStringLiteral("shown")).toBool());
    QCOMPARE(got.unread, expect.value(QStringLiteral("unread")).toBool());
    QCOMPARE(got.mentionMark, expect.value(QStringLiteral("mentionMark")).toBool());
    QCOMPARE(got.alert, expect.value(QStringLiteral("alert")).toString());
    // Rule 2.8: the tray and the taskbar of the desktop are marked with a notification only.
    QCOMPARE(got.trayMark, expect.value(QStringLiteral("badge")).toBool()
                               && expect.value(QStringLiteral("alert")).toString()
                                      == QLatin1String("notification"));
    if (expect.contains(QStringLiteral("byItself"))) {
        QCOMPARE(got.byItself, expect.value(QStringLiteral("byItself")).toBool());
    }
}

void TestGroupAttention::log_data()
{
    QTest::addColumn<QJsonObject>("logCase");
    const QJsonArray cases = casesOf(QStringLiteral("log"));
    QCOMPARE(cases.size(), 5);
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        QTest::newRow(qPrintable(one.value(QStringLiteral("name")).toString())) << one;
    }
}

void TestGroupAttention::log()
{
    QFETCH(QJsonObject, logCase);
    Settings& profile = profileSettings();
    profile.setHiddenMembers({});
    KeptGroup kept(profile, boxes);
    // What the group holds: the read messages first, then those unread, as every case has them.
    bool unreadBegan = false;
    for (const QJsonValue& value : logCase.value(QStringLiteral("messages")).toArray()) {
        const QJsonObject message = value.toObject();
        const bool unread = message.value(QStringLiteral("unread")).toBool();
        QVERIFY(unread || !unreadBegan);
        unreadBegan = unread;
        kept.arrive(message, unread);
    }
    for (const QJsonValue& value : logCase.value(QStringLiteral("reactions")).toArray()) {
        const QJsonArray reaction = value.toArray();
        kept.react(reaction.at(0).toString(), reaction.at(1).toString(), reaction.at(2).toString());
    }
    QStringList hidden;
    for (const QJsonValue& value : logCase.value(QStringLiteral("hidden")).toArray()) {
        hidden << kept.keyOf(value.toString()).toString();
    }
    profile.setHiddenMembers(hidden);

    int number = 0;
    for (const QJsonValue& value : logCase.value(QStringLiteral("steps")).toArray()) {
        const QJsonObject step = value.toObject();
        const QString what = step.value(QStringLiteral("do")).toString();
        ++number;
        if (what == QLatin1String("hide")) {
            kept.hide(step.value(QStringLiteral("key")).toString());
        } else if (what == QLatin1String("show")) {
            kept.show(step.value(QStringLiteral("key")).toString());
        } else if (what == QLatin1String("arrive")) {
            kept.arrive(step.value(QStringLiteral("message")).toObject(), true);
        } else if (what == QLatin1String("react")) {
            kept.react(step.value(QStringLiteral("on")).toString(),
                       step.value(QStringLiteral("by")).toString(),
                       step.value(QStringLiteral("emoji")).toString());
        } else if (what == QLatin1String("delete")) {
            kept.erase(step.value(QStringLiteral("id")).toString());
        } else {
            QFAIL(qPrintable(QStringLiteral("unknown step ") + what));
        }
        QJsonObject expected = step.value(QStringLiteral("then")).toObject();
        expected.insert(QStringLiteral("reactions"),
                        sortedReactions(expected.value(QStringLiteral("reactions")).toArray()));
        const QJsonObject got = kept.view();
        if (got != expected) {
            qWarning().noquote() << "step" << number << what << "got"
                                 << QJsonDocument(got).toJson(QJsonDocument::Compact) << "expected"
                                 << QJsonDocument(expected).toJson(QJsonDocument::Compact);
        }
        QCOMPARE(got, expected);
    }
    profile.setHiddenMembers({});
}

/**
 * Section 3.3 rules 1 and 7: what a hidden member sends goes through the dispatcher into the
 * conversation and is confirmed to them, as anyone's; the log does not show it, and shows it
 * again once they are shown.
 */
void TestGroupAttention::aHiddenMembersMessageIsKeptAndConfirmed()
{
    Settings& profile = profileSettings();
    profile.setHiddenMembers({});
    KeptGroup kept(profile, boxes);
    profile.setHiddenMembers({kept.keyOf(QStringLiteral("K_B")).toString()});
    kept.arrive(QJsonObject{{QStringLiteral("id"), QStringLiteral("m1")},
                            {QStringLiteral("author"), QStringLiteral("K_B")}},
                true);
    QCOMPARE(kept.view().value(QStringLiteral("shown")).toArray(), QJsonArray());
    QCOMPARE(kept.unread, 0);
    QCOMPARE(kept.receipts(), 1);
    kept.show(QStringLiteral("K_B"));
    QCOMPARE(kept.view().value(QStringLiteral("shown")).toArray(),
             QJsonArray{QStringLiteral("m1")});
    profile.setHiddenMembers({});
}

/**
 * Section 3.3 rule 1: the files of a member hidden here are kept and not in the files of the
 * group's dossier; a page of them reads on past theirs, so that it is short only at the end.
 */
void TestGroupAttention::theFilesOfAHiddenMemberAreNotListed()
{
    Settings& profile = profileSettings();
    profile.setHiddenMembers({});
    KeptGroup kept(profile, boxes);
    kept.fileOf(QStringLiteral("K_C"), QStringLiteral("c1.jpg"), 'a');
    kept.fileOf(QStringLiteral("K_B"), QStringLiteral("b1.jpg"), 'b');
    kept.fileOf(QStringLiteral("K_C"), QStringLiteral("c2.jpg"), 'c');
    kept.fileOf(QStringLiteral("K_B"), QStringLiteral("b2.jpg"), 'd');
    kept.fileOf(QStringLiteral("K_B"), QStringLiteral("b3.jpg"), 'e');
    QCOMPARE(kept.files(10), (QStringList{QStringLiteral("b3.jpg"), QStringLiteral("b2.jpg"),
                                          QStringLiteral("c2.jpg"), QStringLiteral("b1.jpg"),
                                          QStringLiteral("c1.jpg")}));
    profile.setHiddenMembers({kept.keyOf(QStringLiteral("K_B")).toString()});
    QCOMPARE(kept.files(2), (QStringList{QStringLiteral("c2.jpg"), QStringLiteral("c1.jpg")}));
    QCOMPARE(kept.files(1), QStringList{QStringLiteral("c2.jpg")});
    profile.setHiddenMembers({});
    QCOMPARE(kept.files(2), (QStringList{QStringLiteral("b3.jpg"), QStringLiteral("b2.jpg")}));
}

void TestGroupAttention::thePushCasesAreThePhones()
{
    QCOMPARE(casesOf(QStringLiteral("preview")).size(), 15);
    QCOMPARE(casesOf(QStringLiteral("sender")).size(), 5);
    QCOMPARE(casesOf(QStringLiteral("wakes")).size(), 2);
    QSKIP("The desktop has no push: no preview, no m, no 190/03 set (docs/PUSH_PREVIEWS.md)");
}

int main(int argc, char* argv[])
{
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // Settings reads and creates its folder under the home folder: a scratch one, not the user's.
    QTemporaryDir home;
    if (!home.isValid()) {
        return 1;
    }
    qputenv("HOME", home.path().toLocal8Bit());
    QApplication app(argc, argv);
    TestGroupAttention test;
    return QTest::qExec(&test, argc, argv);
}

#include "groupattention_test.moc"
