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

// KHANDAQ (MSG-45, task 52): the double-tap reaction of a computer against every case of
// tools/quick-reaction/quick_reaction_vectors.json it has, read where the repository keeps it
// (docs/QUICK-REACTION.md section 8): the value a double click puts, the choices of the setting, the
// toggle through the function a pick in the bar of the menu calls (SessionChatLog::toggleOwnReaction),
// the lines that take a reaction and the parts a double click reacts on. The test builds on the code
// before the rules (Air::QuickReaction) too, where each of their cases fails and says so: the series
// starts red (section 8).

#include "src/core/icoreidhandler.h"
#include "src/core/toxid.h"
#include "src/core/toxpk.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/message.h"
#include "src/model/sessionchatlog.h"
#include "src/persistence/history.h"

#if defined(__has_include)
#if __has_include("src/model/air/airquickreaction.h")
#include "src/model/air/airquickreaction.h"
#define KHANDAQ_QUICK_REACTION_RULES 1
#endif
#endif

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QMap>
#include <QtTest/QtTest>

#include <algorithm>
#include <iterator>

#ifndef KHANDAQ_QUICK_REACTION_VECTORS
#error "KHANDAQ_QUICK_REACTION_VECTORS names tools/quick-reaction/quick_reaction_vectors.json (cmake/Testing.cmake)"
#endif

namespace {
#ifndef KHANDAQ_QUICK_REACTION_RULES
const char missingRules[] = "There are no rules of the double-tap reaction yet: no "
                            "src/model/air/airquickreaction.h (Air::QuickReaction)";
#endif

QJsonObject vectors()
{
    QFile file(QStringLiteral(KHANDAQ_QUICK_REACTION_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

QJsonArray cases(const QString& name)
{
    return vectors().value(QStringLiteral("cases")).toObject().value(name).toArray();
}

/** Whether the case is for this client: one the vectors give to others alone is not. */
bool forTheDesktop(const QJsonObject& one)
{
    const QJsonValue only = one.value(QStringLiteral("only"));
    return only.isUndefined() || only.toArray().contains(QStringLiteral("desktop"));
}

/** A text of the vectors; null is none. */
QString textOrNone(const QJsonValue& value)
{
    return value.isString() ? value.toString() : QString();
}

QStringList textsOf(const QJsonArray& array)
{
    QStringList out;
    for (const QJsonValue& value : array) {
        out.append(value.toString());
    }
    return out;
}

/** The reactions of a message as the vectors write them: how many chose each emoji, ours too. */
QMap<QString, int> countsOf(const Air::EntryMarks& marks)
{
    QMap<QString, int> out;
    for (const Air::Reaction& reaction : marks.reactions) {
        out.insert(reaction.emoji, reaction.actors.size());
    }
    return out;
}

QMap<QString, int> countsOf(const QJsonObject& reactions)
{
    QMap<QString, int> out;
    for (auto it = reactions.constBegin(); it != reactions.constEnd(); ++it) {
        out.insert(it.key(), it.value().toInt());
    }
    return out;
}

/**
 * The marks of a message with reactions as the vectors give them: each emoji with as many members
 * as its count, ours among them on own.
 */
Air::EntryMarks marksOf(const QJsonObject& reactions, const QString& own)
{
    Air::EntryMarks marks;
    int member = 0;
    for (auto it = reactions.constBegin(); it != reactions.constEnd(); ++it) {
        Air::Reaction reaction{it.key(), {}};
        const int others = it.value().toInt() - (it.key() == own ? 1 : 0);
        for (int i = 0; i < others; ++i) {
            reaction.actors.append(QStringLiteral("member-%1").arg(++member));
        }
        if (it.key() == own) {
            reaction.actors.append(Air::ownReactionActor());
        }
        marks.reactions.append(reaction);
    }
    return marks;
}

class StillIdHandler : public ICoreIdHandler
{
public:
    ToxId getSelfId() const override
    {
        return ToxId();
    }

    ToxPk getSelfPublicKey() const override
    {
        static const uint8_t key[ToxPk::size] = {5};
        return ToxPk(key);
    }

    QString getUsername() const override
    {
        return QStringLiteral("Me");
    }
};

ToxPk keyOf(uint8_t fill)
{
    uint8_t bytes[ToxPk::size];
    std::fill(std::begin(bytes), std::end(bytes), fill);
    return ToxPk(bytes);
}

#ifdef KHANDAQ_QUICK_REACTION_RULES
using Air::QuickReaction::Line;

Line::Chat chatNamed(const QString& name, bool* known)
{
    *known = true;
    if (name == QLatin1String("person")) {
        return Line::Chat::Person;
    }
    if (name == QLatin1String("group")) {
        return Line::Chat::Group;
    }
    if (name == QLatin1String("saved")) {
        return Line::Chat::Saved;
    }
    *known = false;
    return Line::Chat::Person;
}

Line::Kind kindNamed(const QString& name, bool* known)
{
    *known = true;
    if (name == QLatin1String("message")) {
        return Line::Kind::Message;
    }
    if (name == QLatin1String("call")) {
        return Line::Kind::Call;
    }
    if (name == QLatin1String("service")) {
        return Line::Kind::Service;
    }
    *known = false;
    return Line::Kind::Message;
}

Line::Role roleNamed(const QString& name, bool* known)
{
    *known = true;
    if (name.isEmpty() || name == QLatin1String("member")) {
        return Line::Role::Member;
    }
    if (name == QLatin1String("observer")) {
        return Line::Role::Observer;
    }
    if (name == QLatin1String("left")) {
        return Line::Role::Left;
    }
    *known = false;
    return Line::Role::Member;
}
#endif
} // namespace

class TestAirQuickReaction : public QObject
{
    Q_OBJECT

private slots:
    void theVectorsAreThoseOfTheContract();
    void everyValueCasePutsWhatTheVectorsPut();
    void theChoicesAreThoseOfTheVectors();
    void everyToggleCaseGoesThroughTheFunctionOfTheBar();
    void everyTakesCaseGoesThroughTheOneRuleOfTheLines();
    void everyTargetOfAComputerReactsAsTheVectorsSay();
    void theFullListLeavesOutWhatAReactionCannotCarry();
};

/**
 * The file is version 1 of the contract, with what every client shares: a thumbs up at first, the
 * word of Off, the bytes a reaction packet carries, the most emoji on a message and the quick
 * reactions; no case of it waits for the desktop (pending).
 */
void TestAirQuickReaction::theVectorsAreThoseOfTheContract()
{
    const QJsonObject all = vectors();
    QVERIFY2(!all.isEmpty(), KHANDAQ_QUICK_REACTION_VECTORS);
    QCOMPARE(all.value(QStringLiteral("contract")).toString(), QStringLiteral("docs/QUICK-REACTION.md"));
    QCOMPARE(all.value(QStringLiteral("version")).toInt(), 1);
    QCOMPARE(all.value(QStringLiteral("maxEmoji")).toInt(), Air::EntryMarks::maxEmoji);
    QCOMPARE(textsOf(all.value(QStringLiteral("quickReactions")).toArray()), Air::quickReactions());
    const QJsonObject pending = all.value(QStringLiteral("pending")).toObject();
    QVERIFY2(pending.value(QStringLiteral("desktop")).toArray().isEmpty(),
             "a case of the vectors still waits for the desktop");
    QVERIFY(!cases(QStringLiteral("value")).isEmpty());
    QVERIFY(!cases(QStringLiteral("takes")).isEmpty());
#ifndef KHANDAQ_QUICK_REACTION_RULES
    QFAIL(missingRules);
#else
    QCOMPARE(all.value(QStringLiteral("default")).toString(), Air::QuickReaction::thumbsUp());
    QCOMPARE(all.value(QStringLiteral("off")).toString(), Air::QuickReaction::off());
    QCOMPARE(all.value(QStringLiteral("maxEmojiBytes")).toInt(), Air::maxEmojiBytes);
#endif
}

void TestAirQuickReaction::everyValueCasePutsWhatTheVectorsPut()
{
    const QJsonArray all = cases(QStringLiteral("value"));
    QVERIFY(!all.isEmpty());
#ifndef KHANDAQ_QUICK_REACTION_RULES
    QFAIL(missingRules);
#else
    for (const QJsonValue& value : all) {
        const QJsonObject one = value.toObject();
        if (!forTheDesktop(one)) {
            continue;
        }
        const QString name = one.value(QStringLiteral("name")).toString();
        const QString puts = Air::QuickReaction::value(
            textOrNone(one.value(QStringLiteral("kept"))), one.value(QStringLiteral("hideLiving")).toBool());
        QVERIFY2(puts == textOrNone(one.value(QStringLiteral("puts"))), qPrintable(name + QStringLiteral(": ") + puts));
    }
#endif
}

void TestAirQuickReaction::theChoicesAreThoseOfTheVectors()
{
    const QJsonArray all = cases(QStringLiteral("choices"));
    QVERIFY(!all.isEmpty());
#ifndef KHANDAQ_QUICK_REACTION_RULES
    QFAIL(missingRules);
#else
    for (const QJsonValue& value : all) {
        const QJsonObject one = value.toObject();
        const bool hideLiving = one.value(QStringLiteral("hideLiving")).toBool();
        QCOMPARE(Air::QuickReaction::choices(hideLiving), textsOf(one.value(QStringLiteral("choices")).toArray()));
        // The quick reactions among them are those the bar of the menu offers.
        QStringList quick = Air::QuickReaction::choices(hideLiving);
        quick.removeAll(Air::QuickReaction::every());
        quick.removeAll(Air::QuickReaction::off());
        QCOMPARE(quick, Air::quickReactions(hideLiving));
    }
#endif
}

/**
 * Each toggle of the vectors on a message of its reactions, ours among them, through what a pick of
 * the bar calls and a double click calls too: ours after it, how many hold each emoji, and whether
 * anything changed.
 */
void TestAirQuickReaction::everyToggleCaseGoesThroughTheFunctionOfTheBar()
{
    const QJsonArray all = cases(QStringLiteral("toggle"));
    QVERIFY(!all.isEmpty());
    StillIdHandler idHandler;
    FriendList friendList;
    GroupList groupList;
    SessionChatLog log(idHandler, friendList, groupList);
    const ToxPk maryam = keyOf(0x22);
    int place = 0;
    for (const QJsonValue& value : all) {
        const QJsonObject one = value.toObject();
        if (!forTheDesktop(one)) {
            continue;
        }
        const QString name = one.value(QStringLiteral("name")).toString();
        const ChatLogIdx idx(static_cast<size_t>(place++));
        Message message;
        message.isAction = false;
        message.content = name;
        message.timestamp = QDateTime::currentDateTime();
        message.wireId = QByteArray::fromHex("0000000a");
        const QString own = textOrNone(one.value(QStringLiteral("own")));
        log.insertCompleteMessageAtIdx(
            idx, maryam, QStringLiteral("Maryam"),
            ChatLogMessage{MessageState::complete, message,
                           marksOf(one.value(QStringLiteral("reactions")).toObject(), own), QStringList()});
        QCOMPARE(log.at(idx).getContentAsMessage().marks.emojiOf(Air::ownReactionActor()), own);

        QString ownAfter = QStringLiteral("unset");
        const bool changed =
            log.toggleOwnReaction(idx, one.value(QStringLiteral("picked")).toString(), &ownAfter);
        QVERIFY2(changed == one.value(QStringLiteral("changed")).toBool(), qPrintable(name));
        const Air::EntryMarks& after = log.at(idx).getContentAsMessage().marks;
        QVERIFY2(after.emojiOf(Air::ownReactionActor()) == textOrNone(one.value(QStringLiteral("ownAfter"))),
                 qPrintable(name));
        if (changed) {
            QVERIFY2(ownAfter == after.emojiOf(Air::ownReactionActor()), qPrintable(name));
        }
        QVERIFY2(countsOf(after) == countsOf(one.value(QStringLiteral("reactionsAfter")).toObject()),
                 qPrintable(name));
    }
}

void TestAirQuickReaction::everyTakesCaseGoesThroughTheOneRuleOfTheLines()
{
    const QJsonArray all = cases(QStringLiteral("takes"));
    QVERIFY(!all.isEmpty());
#ifndef KHANDAQ_QUICK_REACTION_RULES
    QFAIL(missingRules);
#else
    int checked = 0;
    for (const QJsonValue& value : all) {
        const QJsonObject one = value.toObject();
        if (!forTheDesktop(one)) {
            continue;
        }
        const QString name = one.value(QStringLiteral("name")).toString();
        const QJsonObject facts = one.value(QStringLiteral("facts")).toObject();
        bool chatKnown = false;
        bool kindKnown = false;
        bool roleKnown = false;
        Line line;
        line.chat = chatNamed(facts.value(QStringLiteral("chat")).toString(), &chatKnown);
        line.kind = kindNamed(facts.value(QStringLiteral("line")).toString(), &kindKnown);
        line.role = roleNamed(facts.value(QStringLiteral("role")).toString(), &roleKnown);
        QVERIFY2(chatKnown && kindKnown && roleKnown, qPrintable(name));
        line.hasId = facts.value(QStringLiteral("hasId")).toBool();
        line.groupPrivate = facts.value(QStringLiteral("groupPrivate")).toBool();
        line.choosing = facts.value(QStringLiteral("choosing")).toBool();
        QVERIFY2(Air::QuickReaction::takes(line) == one.value(QStringLiteral("reacts")).toBool(), qPrintable(name));
        ++checked;
    }
    // Every case but the one of the private chat with a member, which only iOS has.
    QCOMPARE(checked, all.size() - 1);
#endif
}

/**
 * Each part of a message a computer has: a double click on the words, the time and the marks and a
 * large emoji reacts on a line that is active; on what acts on a click of its own, or opens at the
 * first click, it does not; nothing waits for a second click on a computer.
 */
void TestAirQuickReaction::everyTargetOfAComputerReactsAsTheVectorsSay()
{
    const QJsonArray all = cases(QStringLiteral("targets"));
    QVERIFY(!all.isEmpty());
#ifndef KHANDAQ_QUICK_REACTION_RULES
    QFAIL(missingRules);
#else
    QStringList parts;
    for (const QJsonValue& value : all) {
        const QJsonObject one = value.toObject();
        if (one.value(QStringLiteral("device")).toString() != QLatin1String("computer") || !forTheDesktop(one)) {
            continue;
        }
        const QString name = one.value(QStringLiteral("name")).toString();
        const QString partName = one.value(QStringLiteral("part")).toString();
        const Air::QuickReaction::Part part = Air::QuickReaction::partNamed(partName);
        QVERIFY2(part != Air::QuickReaction::Part::None, qPrintable(name));
        QVERIFY2(Air::QuickReaction::reacts(part, one.value(QStringLiteral("active")).toBool())
                     == one.value(QStringLiteral("reacts")).toBool(),
                 qPrintable(name));
        QVERIFY2(!one.value(QStringLiteral("waits")).toBool(), qPrintable(name));
        if (!parts.contains(partName)) {
            parts.append(partName);
        }
    }
    // Every part the vectors name has a case of a computer.
    QCOMPARE(parts, textsOf(vectors().value(QStringLiteral("parts")).toArray()));
    QCOMPARE(Air::QuickReaction::partNamed(QStringLiteral("bubble")), Air::QuickReaction::Part::None);
#endif
}

/**
 * KHANDAQ (D13): the full list, of the menu of a message and of the setting, offers the emoji of each
 * set the picker offers, never a shortcode a pack lists first, and leaves out an emoji a reaction
 * packet does not carry (more than 16 bytes in UTF-8): a family of three.
 */
void TestAirQuickReaction::theFullListLeavesOutWhatAReactionCannotCarry()
{
#ifndef KHANDAQ_QUICK_REACTION_RULES
    QFAIL(missingRules);
#else
    const QString grinning = QStringLiteral("\U0001F600");
    const QString smiling = QStringLiteral("\U0001F642");
    const QString family = QStringLiteral("\U0001F468\u200D\U0001F469\u200D\U0001F467");
    const QString thumbsUp = QStringLiteral("\U0001F44D");
    const QString mosque = QStringLiteral("\U0001F54C");
    QVERIFY(family.toUtf8().size() > Air::maxEmojiBytes);
    const QList<QStringList> sets{{grinning, QStringLiteral(":D")},
                                  {QStringLiteral(":)"), smiling},
                                  {family},
                                  {thumbsUp},
                                  {mosque}};
    QCOMPARE(Air::QuickReaction::everyReaction(sets, false), (QStringList{grinning, smiling, thumbsUp, mosque}));
    // With Hide emoji of living beings on, no face and no family.
    QCOMPARE(Air::QuickReaction::everyReaction(sets, true), (QStringList{thumbsUp, mosque}));
    QVERIFY(!Air::QuickReaction::carried(family));
    QVERIFY(Air::QuickReaction::carried(thumbsUp));
    QVERIFY(!Air::QuickReaction::carried(QString()));
#endif
}

QTEST_GUILESS_MAIN(TestAirQuickReaction)
#include "airquickreaction_test.moc"
