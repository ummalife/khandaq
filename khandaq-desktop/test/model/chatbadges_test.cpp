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

// KHANDAQ (task 19 B, 03.12.2026): the new reactions to our messages and the unread mentions of us
// on the chat list (docs/DESIGN-chatlist-badges.md), against the cases the clients share, read
// where the repository keeps them (tools/chatlist-badges/badge_vectors.json): each chat case runs
// its events through what ChatHistory and the view do with them (the rules of airchatbadges, the
// mention block and the reply head as the words carry them), and the row, the seen rule, where a
// chat opens and the counts through the functions the list and the view call. What ChatHistory,
// the store, the list and the buttons do round them is in chathistory_test, airlistview_test and
// chatbadgejump_test.

#include "src/model/air/airchatbadges.h"
#include "src/model/air/airlocalstore.h"
#include "src/model/air/airmention.h"
#include "src/model/air/airmodel.h"
#include "src/widget/air/airwidgets.h"

#include <QCryptographicHash>
#include <QElapsedTimer>
#include <QFile>
#include <QHash>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QSet>
#include <QtTest/QtTest>

#ifndef KHANDAQ_BADGE_VECTORS
#error "KHANDAQ_BADGE_VECTORS names tools/chatlist-badges/badge_vectors.json (cmake/Testing.cmake)"
#endif

using namespace Air;

namespace {

QJsonObject vectors()
{
    QFile file(QStringLiteral(KHANDAQ_BADGE_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

QJsonArray casesOf(const QString& section)
{
    return vectors().value(QStringLiteral("cases")).toObject().value(section).toArray();
}

/** The key a name of the vectors stands for: 64 hexadecimal digits, as a key in a group. */
QString keyOf(const QString& name)
{
    return QString::fromLatin1(
               QCryptographicHash::hash(name.toUtf8(), QCryptographicHash::Sha256).toHex())
        .toUpper();
}

QStringList stringsOf(const QJsonValue& value)
{
    QStringList strings;
    for (const QJsonValue& one : value.toArray()) {
        strings.append(one.toString());
    }
    return strings;
}

QJsonValue orNull(const QString& text)
{
    return text.isEmpty() ? QJsonValue() : QJsonValue(text);
}

/**
 * One chat of a case on this client: its messages in the order of the log, each with the words it
 * carries (the mention block and the reply head as on the wire) and the reactions it holds, and
 * the marks of the chat. Each event does what ChatHistory and the view do with it: a message is
 * looked at by mentionsUs, a reaction counts by reactionCounts when its emoji is new on a message
 * of ours, an edit goes through mentionAfterEdit, and what is seen, deleted, blocked or cleared
 * goes from the marks as the book takes it. A message is known by its id, its time stands for its
 * place in the log, and a key of the vectors by keyOf.
 */
class VectorChat
{
public:
    explicit VectorChat(const QJsonObject& chatCase)
        : group{chatCase.value(QStringLiteral("kind")).toString() == QStringLiteral("group")}
        , me{chatCase.value(QStringLiteral("me")).toString()}
    {
        for (const QString& key : stringsOf(chatCase.value(QStringLiteral("blocked")))) {
            blocked.insert(key);
        }
        for (const QString& key : stringsOf(chatCase.value(QStringLiteral("hidden")))) {
            blocked.insert(key);
        }
        for (const QJsonValue& message : chatCase.value(QStringLiteral("messages")).toArray()) {
            add(message.toObject(), false);
        }
    }

    void run(const QJsonObject& event)
    {
        const QString what = event.value(QStringLiteral("do")).toString();
        const QString id = event.value(QStringLiteral("msg")).toString();
        if (what == QStringLiteral("message")) {
            add(event, true);
        } else if (what == QStringLiteral("react")) {
            react(id, event.value(QStringLiteral("by")).toString(),
                  event.value(QStringLiteral("emoji")).toString());
        } else if (what == QStringLiteral("unreact")) {
            react(id, event.value(QStringLiteral("by")).toString(), QString());
        } else if (what == QStringLiteral("edit")) {
            edit(id, event);
        } else if (what == QStringLiteral("seen")) {
            if (messages.contains(id)) {
                messages[id].seen = true;
                badges.seen(id);
            }
        } else if (what == QStringLiteral("delete")) {
            if (messages.remove(id) > 0) {
                order.removeAll(id);
                badges.drop(id);
            }
        } else if (what == QStringLiteral("block")) {
            const QString key = event.value(QStringLiteral("key")).toString();
            blocked.insert(key);
            badges.dropActor(actorOf(key));
        } else if (what == QStringLiteral("markMentionsRead")) {
            for (const BadgeMark& mark : badges.marks()) {
                if (mark.kind == BadgeKind::Mention && messages.contains(mark.entryKey)) {
                    messages[mark.entryKey].seen = true;
                }
            }
            badges.clear(BadgeKind::Mention);
        } else if (what == QStringLiteral("markReactionsSeen")) {
            badges.clear(BadgeKind::Reaction);
        } else if (what == QStringLiteral("clearHistory")) {
            messages.clear();
            order.clear();
            badges.clear();
        } else {
            QFAIL(qPrintable(QStringLiteral("An event this test does not know: ") + what));
        }
    }

    QJsonObject state() const
    {
        const BadgeSummary& summary = badges.summary();
        QJsonObject reactions;
        reactions.insert(QStringLiteral("count"), summary.reactions);
        reactions.insert(QStringLiteral("messages"), summary.reactedMessages);
        reactions.insert(QStringLiteral("emoji"), orNull(summary.emoji));
        reactions.insert(QStringLiteral("target"), orNull(summary.reactionTarget));
        QJsonObject mentions;
        mentions.insert(QStringLiteral("count"), summary.mentions);
        mentions.insert(QStringLiteral("target"), orNull(summary.mentionTarget));
        QJsonObject state;
        state.insert(QStringLiteral("reactions"), reactions);
        state.insert(QStringLiteral("mentions"), mentions);
        return state;
    }

private:
    struct Message
    {
        QString author;
        QString words;
        bool isPrivate = false;
        bool seen = false;
        qint64 timeMs = 0;
        QHash<QString, QString> reactions;
    };

    static QString actorOf(const QString& name)
    {
        return LocalStore::hashedKey(keyOf(name));
    }

    /** The words of a message as they come: the head of its reply, its mention block, a text. */
    QString wordsOf(const QJsonObject& message, qint64 timeMs) const
    {
        QString words;
        const QString replyTo = message.value(QStringLiteral("replyTo")).toString();
        if (!replyTo.isEmpty()) {
            ReplyMeta head;
            head.localId = 7;
            head.authorKey = keyOf(replyTo);
            head.timeMs = timeMs - 1000;
            head.authorName = replyTo;
            head.words = QStringLiteral("Earlier words");
            words += replyHead(head);
        }
        QVector<Mention> mentions;
        for (const QString& name : stringsOf(message.value(QStringLiteral("mentions")))) {
            Mention mention;
            mention.key = keyOf(name);
            mention.handle = QStringLiteral("m") + QString::number(mentions.size());
            mentions.append(mention);
        }
        words += mentionBlock(mentions);
        words += message.value(QStringLiteral("text")).toString(QStringLiteral("Words"));
        return words;
    }

    bool mentionsUsIn(const Message& message) const
    {
        MentionFacts facts;
        facts.group = group;
        facts.ours = message.author == me;
        facts.isPrivate = message.isPrivate;
        facts.authorBlocked = blocked.contains(message.author);
        facts.keyListed = keyListed(message.words, {keyOf(me)});
        facts.repliesToUs = repliesToUs(message.words, {keyOf(me)});
        return mentionsUs(facts);
    }

    /** A time between those of the messages round place, so that times keep the log's order. */
    qint64 timeAt(int place) const
    {
        const qint64 step = 1000000;
        const qint64 before = place > 0 ? messages.value(order.at(place - 1)).timeMs : 0;
        if (place >= order.size()) {
            return before + step;
        }
        return (before + messages.value(order.at(place)).timeMs) / 2;
    }

    void add(const QJsonObject& from, bool counts)
    {
        const QString id = from.value(QStringLiteral("id")).toString();
        if (messages.contains(id)) {
            // A copy that came again: a relay, the history sync.
            return;
        }
        const int place = from.contains(QStringLiteral("at"))
                              ? from.value(QStringLiteral("at")).toInt()
                              : order.size();
        Message message;
        message.author = from.value(QStringLiteral("author")).toString();
        message.isPrivate = from.value(QStringLiteral("private")).toBool();
        message.seen = !counts;
        message.timeMs = timeAt(place);
        message.words = wordsOf(from, message.timeMs);
        const QJsonObject held = from.value(QStringLiteral("reactions")).toObject();
        for (auto it = held.constBegin(); it != held.constEnd(); ++it) {
            message.reactions.insert(it.key(), it.value().toString());
        }
        messages.insert(id, message);
        order.insert(place, id);
        if (counts && mentionsUsIn(message)) {
            badges.addMention(id, message.timeMs, actorOf(message.author));
        }
    }

    /** A reaction that reaches the chat; one of a key blocked or hidden here never does. */
    void react(const QString& id, const QString& by, const QString& emoji)
    {
        if (!messages.contains(id) || blocked.contains(by)) {
            return;
        }
        Message& message = messages[id];
        const QString before = message.reactions.value(by);
        if (before == emoji) {
            // It holds it already: no change, so nothing is told.
            return;
        }
        if (emoji.isEmpty()) {
            message.reactions.remove(by);
            badges.setReaction(id, message.timeMs, actorOf(by), QString());
            return;
        }
        message.reactions.insert(by, emoji);
        if (reactionCounts(message.author == me, by == me, false)) {
            badges.setReaction(id, message.timeMs, actorOf(by), emoji);
        }
    }

    void edit(const QString& id, const QJsonObject& event)
    {
        if (!messages.contains(id)) {
            return;
        }
        Message& message = messages[id];
        QJsonObject words;
        words.insert(QStringLiteral("mentions"), event.value(QStringLiteral("mentions")));
        words.insert(QStringLiteral("replyTo"), event.value(QStringLiteral("replyTo")));
        message.words = wordsOf(words, message.timeMs);
        switch (mentionAfterEdit(badges.holdsMention(id), !message.seen, mentionsUsIn(message))) {
        case MentionEdit::Add:
            badges.addMention(id, message.timeMs, actorOf(message.author));
            break;
        case MentionEdit::Drop:
            badges.dropMention(id);
            break;
        case MentionEdit::None:
            break;
        }
    }

    const bool group;
    const QString me;
    QSet<QString> blocked;
    QHash<QString, Message> messages;
    QStringList order;
    ChatBadges badges;
};

QString flagName(RowFlag flag)
{
    switch (flag) {
    case RowFlag::Transit:
        return QStringLiteral("transit");
    case RowFlag::Reaction:
        return QStringLiteral("reaction");
    case RowFlag::Mention:
        return QStringLiteral("mention");
    case RowFlag::Unread:
        return QStringLiteral("unread");
    case RowFlag::Pin:
        return QStringLiteral("pin");
    }
    return QString();
}

} // namespace

class TestChatBadges : public QObject
{
    Q_OBJECT
private slots:
    void theVectorsAreThere();
    void everyChatCaseOfTheVectors();
    void everySeenCaseOfTheVectors();
    void everyFlagsCaseOfTheVectors();
    void everyOpenCaseOfTheVectors();
    void everyCountCaseOfTheVectors();
    void marksKeptComeBackInTheirOrder();
    void aLargeGroupCountsFromItsMarksAlone();
};

void TestChatBadges::theVectorsAreThere()
{
    const QJsonObject all = vectors();
    QVERIFY2(!all.isEmpty(), KHANDAQ_BADGE_VECTORS);
    QCOMPARE(all.value(QStringLiteral("rule")).toString(),
             QStringLiteral("docs/DESIGN-chatlist-badges.md"));
    QCOMPARE(all.value(QStringLiteral("countCap")).toInt(), 99);
    QVERIFY(casesOf(QStringLiteral("chat")).size() >= 28);
    QVERIFY(casesOf(QStringLiteral("seen")).size() >= 7);
    QVERIFY(casesOf(QStringLiteral("flags")).size() >= 9);
    QVERIFY(casesOf(QStringLiteral("open")).size() >= 4);
    QVERIFY(!casesOf(QStringLiteral("count")).isEmpty());
}

void TestChatBadges::everyChatCaseOfTheVectors()
{
    for (const QJsonValue& value : casesOf(QStringLiteral("chat"))) {
        const QJsonObject chatCase = value.toObject();
        VectorChat chat(chatCase);
        for (const QJsonValue& event : chatCase.value(QStringLiteral("events")).toArray()) {
            chat.run(event.toObject());
        }
        const QJsonObject said = chat.state();
        const QJsonObject expected = chatCase.value(QStringLiteral("expect")).toObject();
        const QString where = chatCase.value(QStringLiteral("name")).toString()
                              + QStringLiteral(": ")
                              + chatCase.value(QStringLiteral("says")).toString()
                              + QStringLiteral("\n  this client says ")
                              + QString::fromUtf8(QJsonDocument(said).toJson(QJsonDocument::Compact));
        QVERIFY2(said == expected, qPrintable(where));
    }
}

void TestChatBadges::everySeenCaseOfTheVectors()
{
    for (const QJsonValue& value : casesOf(QStringLiteral("seen"))) {
        const QJsonObject seenCase = value.toObject();
        const QJsonArray row = seenCase.value(QStringLiteral("row")).toArray();
        const QJsonArray view = seenCase.value(QStringLiteral("view")).toArray();
        const bool said =
            rowSeen(static_cast<qint64>(row.at(0).toDouble()),
                    static_cast<qint64>(row.at(1).toDouble()),
                    static_cast<qint64>(view.at(0).toDouble()),
                    static_cast<qint64>(view.at(1).toDouble()),
                    seenCase.value(QStringLiteral("onScreen")).toBool());
        QVERIFY2(said == seenCase.value(QStringLiteral("expect")).toBool(),
                 qPrintable(seenCase.value(QStringLiteral("name")).toString()));
    }
}

void TestChatBadges::everyFlagsCaseOfTheVectors()
{
    for (const QJsonValue& value : casesOf(QStringLiteral("flags"))) {
        const QJsonObject flagsCase = value.toObject();
        const QJsonObject row = flagsCase.value(QStringLiteral("row")).toObject();
        QStringList said;
        for (const RowFlag flag :
             rowFlags(row.value(QStringLiteral("transit")).toInt(),
                      row.value(QStringLiteral("reactions")).toInt(),
                      row.value(QStringLiteral("mentions")).toInt(),
                      row.value(QStringLiteral("unread")).toInt(),
                      row.value(QStringLiteral("pinned")).toBool())) {
            said.append(flagName(flag));
        }
        QCOMPARE(said, stringsOf(flagsCase.value(QStringLiteral("expect"))));
    }
}

void TestChatBadges::everyOpenCaseOfTheVectors()
{
    for (const QJsonValue& value : casesOf(QStringLiteral("open"))) {
        const QJsonObject openCase = value.toObject();
        const QJsonObject row = openCase.value(QStringLiteral("row")).toObject();
        const QString mention = row.value(QStringLiteral("mentionTarget")).toString();
        const QString reaction = row.value(QStringLiteral("reactionTarget")).toString();
        QJsonObject said;
        switch (openAt(row.value(QStringLiteral("unread")).toInt(), !mention.isEmpty(),
                       !reaction.isEmpty())) {
        case OpenAt::Unread:
            said.insert(QStringLiteral("at"), QStringLiteral("unread"));
            break;
        case OpenAt::Mention:
            said.insert(QStringLiteral("at"), QStringLiteral("mention"));
            said.insert(QStringLiteral("msg"), mention);
            break;
        case OpenAt::Reaction:
            said.insert(QStringLiteral("at"), QStringLiteral("reaction"));
            said.insert(QStringLiteral("msg"), reaction);
            break;
        case OpenAt::End:
            said.insert(QStringLiteral("at"), QStringLiteral("end"));
            break;
        }
        QVERIFY2(said == openCase.value(QStringLiteral("expect")).toObject(),
                 qPrintable(openCase.value(QStringLiteral("name")).toString()));
    }
}

void TestChatBadges::everyCountCaseOfTheVectors()
{
    // In the digits of the app's language; English writes them as the vectors do.
    for (const QJsonValue& value : casesOf(QStringLiteral("count"))) {
        const QJsonObject countCase = value.toObject();
        QCOMPARE(AirPaint::countText(countCase.value(QStringLiteral("count")).toInt()),
                 countCase.value(QStringLiteral("expect")).toString());
    }
}

/**
 * What the book read back from the history gives the chat: the marks in the order they came, the
 * newest emoji the newest kept, and a mark kept twice once.
 */
void TestChatBadges::marksKeptComeBackInTheirOrder()
{
    BadgeMark first;
    first.kind = BadgeKind::Reaction;
    first.entryKey = QStringLiteral("e1");
    first.messageMs = 2000;
    first.actor = QStringLiteral("a");
    first.emoji = QStringLiteral("👍");
    BadgeMark second = first;
    second.entryKey = QStringLiteral("e0");
    second.messageMs = 1000;
    second.emoji = QStringLiteral("❤️");
    BadgeMark mention;
    mention.kind = BadgeKind::Mention;
    mention.entryKey = QStringLiteral("e2");
    mention.messageMs = 3000;
    mention.actor = QStringLiteral("b");
    const ChatBadges badges({first, second, mention, second});
    QCOMPARE(badges.marks().size(), 3);
    const BadgeSummary& summary = badges.summary();
    QCOMPARE(summary.reactions, 2);
    QCOMPARE(summary.reactedMessages, 2);
    QCOMPARE(summary.emoji, QStringLiteral("❤️"));
    QCOMPARE(summary.reactionTarget, QStringLiteral("e0"));
    QCOMPARE(summary.reactionTargetMs, qint64{1000});
    QCOMPARE(summary.mentions, 1);
    QCOMPARE(summary.mentionTarget, QStringLiteral("e2"));
    QVERIFY(badges.holds(QStringLiteral("e1")));
    QVERIFY(badges.holdsMention(QStringLiteral("e2")));
    QVERIFY(!badges.holdsMention(QStringLiteral("e1")));
}

/**
 * §8: a group of 10 000 messages with 500 unread mentions. Its summary comes from the marks alone,
 * the first jump goes to the oldest mention, and reading the summary, as each paint of the row
 * does, costs a look in memory.
 */
void TestChatBadges::aLargeGroupCountsFromItsMarksAlone()
{
    ChatBadges badges;
    QElapsedTimer took;
    took.start();
    // Newest first, as a history sync may bring them.
    for (int message = 9999; message >= 0; --message) {
        if (message % 20 == 3) {
            badges.addMention(QStringLiteral("m%1").arg(message), 1000LL * message,
                              QStringLiteral("author"));
        }
    }
    const qint64 adding = took.elapsed();
    QCOMPARE(badges.summary().mentions, 500);
    QCOMPARE(badges.summary().mentionTarget, QStringLiteral("m3"));
    took.restart();
    int read = 0;
    for (int paint = 0; paint < 100000; ++paint) {
        read += badges.summary().mentions;
    }
    QCOMPARE(read, 500 * 100000);
    const qint64 painting = took.elapsed();
    QVERIFY2(adding < 2000, qPrintable(QStringLiteral("%1 ms to note them").arg(adding)));
    QVERIFY2(painting < 500, qPrintable(QStringLiteral("%1 ms to read them").arg(painting)));
    // Seen one by one from the oldest, as the jumps go: each time the next is the first.
    took.restart();
    for (int message = 3; message < 10000; message += 20) {
        QCOMPARE(badges.summary().mentionTarget, QStringLiteral("m%1").arg(message));
        QVERIFY(badges.seen(QStringLiteral("m%1").arg(message)));
    }
    QVERIFY(badges.summary().isEmpty());
    QVERIFY2(took.elapsed() < 2000, qPrintable(QStringLiteral("%1 ms").arg(took.elapsed())));
}

QTEST_GUILESS_MAIN(TestChatBadges)
#include "chatbadges_test.moc"
