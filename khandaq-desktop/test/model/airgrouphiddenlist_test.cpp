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

// KHANDAQ (task 46, GRP-31): a group's member list hidden from its ordinary members against the
// shared vectors of docs/GROUP-HIDDEN-LIST.md, read where the repository keeps them
// (tools/groups/hidden_list_vectors.json), never from a copy. Every case of every part: the packets
// byte by byte, what a receiver reads or drops, the state taken, what a setter writes, what goes to
// a member who joins, when a setter's changes go, and what the screens show. Each part counts the
// cases it ran against the file and against the contract, so that none is skipped unseen.

#include "src/model/air/airgrouphiddenlist.h"
#include "src/model/air/aircommunity.h"

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QStringList>
#include <QtTest/QtTest>

#include <limits>

#ifndef KHANDAQ_GROUP_HIDDEN_LIST_VECTORS
#error "KHANDAQ_GROUP_HIDDEN_LIST_VECTORS names the vectors of the contract (cmake/Testing.cmake)"
#endif

using namespace Air;
namespace Hidden = Air::GroupHiddenList;

namespace {
// The cases of each part, as the file has them for version 1 of the contract: 72 in all.
constexpr int packetCases = 4;
constexpr int readCases = 14;
constexpr int stateCases = 20;
constexpr int setAtCases = 4;
constexpr int joinCases = 7;
constexpr int changeCases = 8;
constexpr int viewCases = 15;
constexpr int allCases = 72;

QJsonObject vectors()
{
    QFile file(QStringLiteral(KHANDAQ_GROUP_HIDDEN_LIST_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

QJsonArray vectorGroup(const char* name)
{
    return vectors().value(QString::fromLatin1(name)).toArray();
}

QJsonValue at(const QJsonObject& object, const char* key)
{
    return object.value(QString::fromLatin1(key));
}

QString stringOf(const QJsonObject& object, const char* key)
{
    return at(object, key).toString();
}

bool boolOf(const QJsonObject& object, const char* key)
{
    return at(object, key).toBool();
}

qint64 int64Of(const QJsonObject& object, const char* key)
{
    return static_cast<qint64>(at(object, key).toDouble());
}

/**
 * A u64 of the vectors. JSON hands numbers over as doubles, exact up to 2^53: the times of the
 * cases are, and the one past it is the greatest u64, which the double rounds up to 2^64.
 */
quint64 u64Of(const QJsonValue& value)
{
    const double number = value.toDouble();
    if (number >= 18446744073709551615.0) {
        return std::numeric_limits<quint64>::max();
    }
    return static_cast<quint64>(number);
}

QByteArray hexBytes(const QJsonObject& object, const char* key)
{
    return QByteArray::fromHex(stringOf(object, key).toLatin1());
}

bool isName(const QString& value, const char* name)
{
    return value == QLatin1String(name);
}

/** A state of the vectors, {setAt, hidden}; null is none (setAt 0). */
Hidden::State stateOf(const QJsonValue& value)
{
    Hidden::State state;
    if (!value.isObject()) {
        return state;
    }
    const QJsonObject fields = value.toObject();
    state.setAt = u64Of(at(fields, "setAt"));
    state.hidden = int64Of(fields, "hidden") == 1;
    return state;
}

/** A founder or a moderator; "unknown" (toxcore does not know it yet) and "left" are neither. */
bool managesAs(const QString& role)
{
    return isName(role, "founder") || isName(role, "moderator");
}

GroupRole roleOf(const QString& role)
{
    if (isName(role, "founder")) {
        return GroupRole::Founder;
    }
    if (isName(role, "moderator")) {
        return GroupRole::Moderator;
    }
    return isName(role, "observer") ? GroupRole::Observer : GroupRole::Member;
}

QString outcomeName(Hidden::Outcome outcome)
{
    switch (outcome) {
    case Hidden::Outcome::Newer:
        return QStringLiteral("newer");
    case Hidden::Outcome::Same:
        return QStringLiteral("same");
    case Hidden::Outcome::Older:
        return QStringLiteral("older");
    case Hidden::Outcome::Dropped:
        break;
    }
    return QStringLiteral("dropped");
}

QString roleLineName(GroupRole role)
{
    switch (role) {
    case GroupRole::Moderator:
        return QStringLiteral("moderator");
    case GroupRole::Member:
        return QStringLiteral("member");
    case GroupRole::Observer:
        return QStringLiteral("observer");
    case GroupRole::Founder:
        break;
    }
    return QStringLiteral("founder");
}

QStringList stringsOf(const QJsonValue& value)
{
    QStringList out;
    for (const QJsonValue item : value.toArray()) {
        out.append(item.toString());
    }
    return out;
}

QString canonicalState(const Hidden::State& state)
{
    if (state.isEmpty()) {
        return QStringLiteral("null");
    }
    return QString::number(state.setAt) + QLatin1Char(' ') + QString::number(state.hidden ? 1 : 0);
}

QString caseName(const QJsonObject& c)
{
    return stringOf(c, "id");
}
} // namespace

class TestAirGroupHiddenList : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void theConstantsAreTheContracts();
    void everyPacketIsBuiltByteByByteAndReadBack();
    void aReceiverReadsOrDropsByTheBytesAlone();
    void aStateIsTakenFromAManagerAloneAndOnlyWhenNewer();
    void aSetterWritesAStateNewerThanItsOwn();
    void aManagerSendsItsStateToAMemberWhoJoinsNowAndLater();
    void aSettersChangesGoAtMostOnceIn30SecondsTheLastOneAlone();
    void theScreensShowWhatTheRoleAndTheStateSay();
    void theListOfTheDossierKeepsTheRowsOfTheView();
    void aLineOfTheLogIsKnownByItsWords();
    void aChangeWaitingIsDroppedWithItsGroup();
    void aMemberKeyIs64HexDigitsAndNothingElse();
};

void TestAirGroupHiddenList::initTestCase()
{
    const QJsonObject all = vectors();
    QVERIFY2(!all.isEmpty(), "tools/groups/hidden_list_vectors.json was not read: "
                             KHANDAQ_GROUP_HIDDEN_LIST_VECTORS);
    QCOMPARE(stringOf(all, "rule"), QStringLiteral("docs/GROUP-HIDDEN-LIST.md"));
    const int total = vectorGroup("packets").size() + vectorGroup("reads").size()
                      + vectorGroup("state").size() + vectorGroup("setAt").size()
                      + vectorGroup("join").size() + vectorGroup("changes").size()
                      + vectorGroup("view").size();
    QCOMPARE(total, allCases);
}

void TestAirGroupHiddenList::theConstantsAreTheContracts()
{
    const QJsonObject c = vectors().value(QStringLiteral("constants")).toObject();
    QByteArray magic;
    for (const quint8 byte : Hidden::magic) {
        magic.append(static_cast<char>(byte));
    }
    QCOMPARE(hexBytes(c, "magic"), magic);
    QCOMPARE(int64Of(c, "version"), static_cast<qint64>(Hidden::version));
    QCOMPARE(int64Of(at(c, "packets").toObject(), "state"), static_cast<qint64>(Hidden::pktState));
    QCOMPARE(int64Of(c, "stateSize"), static_cast<qint64>(Hidden::stateSize));
    QCOMPARE(int64Of(c, "flagChange"), static_cast<qint64>(Hidden::flagChange));
    QCOMPARE(u64Of(at(c, "clockSlackSeconds")), Hidden::clockSlackSeconds);
    QCOMPARE(int64Of(c, "joinDelaySeconds") * 1000, static_cast<qint64>(Hidden::joinDelayMs));
    QCOMPARE(int64Of(c, "joinJitterSeconds") * 1000, static_cast<qint64>(Hidden::joinJitterMs));
    QCOMPARE(int64Of(c, "changeSeconds") * 1000, Hidden::changeMs);
    QCOMPARE(stringOf(c, "communityChatId"), QString::fromLatin1(Community::chatIdHex));
}

void TestAirGroupHiddenList::everyPacketIsBuiltByteByByteAndReadBack()
{
    const QJsonArray cases = vectorGroup("packets");
    QCOMPARE(cases.size(), packetCases);
    for (const QJsonValue value : cases) {
        const QJsonObject c = value.toObject();
        const QJsonObject fields = at(c, "fields").toObject();
        const QByteArray built =
            Hidden::packetOf(static_cast<quint8>(int64Of(fields, "flags")),
                             u64Of(at(fields, "setAt")),
                             static_cast<quint8>(int64Of(fields, "hidden")));
        QVERIFY2(built == hexBytes(c, "hex"), qPrintable(caseName(c)));
        QVERIFY2(Hidden::isOurs(built), qPrintable(caseName(c)));
        // The builder of a state writes the same bytes.
        Hidden::State state;
        state.setAt = u64Of(at(fields, "setAt"));
        state.hidden = int64Of(fields, "hidden") == 1;
        QVERIFY2(Hidden::packet(state, int64Of(fields, "flags") == 1) == built,
                 qPrintable(caseName(c)));
        const QJsonObject expected = at(c, "read").toObject();
        const Hidden::Read read = Hidden::read(built);
        QVERIFY2(read.ok, qPrintable(caseName(c)));
        QCOMPARE(read.change, boolOf(expected, "change"));
        QCOMPARE(read.state.setAt, u64Of(at(expected, "setAt")));
        QCOMPARE(read.state.hidden, int64Of(expected, "hidden") == 1);
    }
}

void TestAirGroupHiddenList::aReceiverReadsOrDropsByTheBytesAlone()
{
    const QJsonArray cases = vectorGroup("reads");
    QCOMPARE(cases.size(), readCases);
    for (const QJsonValue value : cases) {
        const QJsonObject c = value.toObject();
        const Hidden::Read read = Hidden::read(hexBytes(c, "hex"));
        if (at(c, "read").isNull()) {
            QVERIFY2(!read.ok, qPrintable(caseName(c)));
            QCOMPARE(Hidden::reasonName(read.reason), stringOf(c, "reason"));
            continue;
        }
        QVERIFY2(read.ok, qPrintable(caseName(c)));
        QCOMPARE(read.reason, Hidden::Reason::None);
        const QJsonObject expected = at(c, "read").toObject();
        QCOMPARE(read.change, boolOf(expected, "change"));
        QCOMPARE(read.state.setAt, u64Of(at(expected, "setAt")));
        QCOMPARE(read.state.hidden, int64Of(expected, "hidden") == 1);
    }
    // Ours by the head alone: the callbacks hand every 02 6D to the reader, which says why it drops one.
    QVERIFY(Hidden::isOurs(QByteArray::fromHex("667788113435026D")));
    QVERIFY(!Hidden::isOurs(QByteArray::fromHex("667788113435026C")));
    QVERIFY(!Hidden::isOurs(QByteArray::fromHex("667788113435026E")));
    QVERIFY(!Hidden::isOurs(QByteArray::fromHex("6677881134350266")));
    QVERIFY(!Hidden::isOurs(QByteArray::fromHex("667788113435026D").left(7)));
}

void TestAirGroupHiddenList::aStateIsTakenFromAManagerAloneAndOnlyWhenNewer()
{
    const QJsonArray cases = vectorGroup("state");
    QCOMPARE(cases.size(), stateCases);
    for (const QJsonValue value : cases) {
        const QJsonObject c = value.toObject();
        const QJsonObject expect = at(c, "expect").toObject();
        const Hidden::State held = stateOf(at(c, "held"));
        const Hidden::Taken taken =
            Hidden::take(held, hexBytes(c, "hex"), managesAs(stringOf(c, "role")),
                         boolOf(c, "community"), u64Of(at(c, "now")));
        QVERIFY2(outcomeName(taken.outcome) == stringOf(expect, "outcome"),
                 qPrintable(caseName(c) + QStringLiteral(": ") + outcomeName(taken.outcome)));
        QVERIFY2(Hidden::reasonName(taken.reason) == stringOf(expect, "reason"),
                 qPrintable(caseName(c) + QStringLiteral(": ")
                            + Hidden::reasonName(taken.reason)));
        QVERIFY2(canonicalState(taken.held) == canonicalState(stateOf(at(expect, "held"))),
                 qPrintable(caseName(c) + QStringLiteral(": ") + canonicalState(taken.held)));
        // No line given is none.
        QVERIFY2(Hidden::lineKey(taken.line) == stringOf(expect, "line"),
                 qPrintable(caseName(c) + QStringLiteral(": ") + Hidden::lineKey(taken.line)));
    }
}

void TestAirGroupHiddenList::aSetterWritesAStateNewerThanItsOwn()
{
    const QJsonArray cases = vectorGroup("setAt");
    QCOMPARE(cases.size(), setAtCases);
    for (const QJsonValue value : cases) {
        const QJsonObject c = value.toObject();
        Hidden::State held;
        if (!at(c, "heldSetAt").isNull()) {
            held.setAt = u64Of(at(c, "heldSetAt"));
            held.hidden = true;
        }
        QVERIFY2(Hidden::setAtFor(held, u64Of(at(c, "now"))) == u64Of(at(c, "expect")),
                 qPrintable(caseName(c)));
        // The state written is newer than the one held, whatever either says.
        Hidden::State written;
        written.setAt = Hidden::setAtFor(held, u64Of(at(c, "now")));
        written.hidden = false;
        QVERIFY2(held.isEmpty() || Hidden::compare(written, held) > 0, qPrintable(caseName(c)));
    }
}

void TestAirGroupHiddenList::aManagerSendsItsStateToAMemberWhoJoinsNowAndLater()
{
    const QJsonArray cases = vectorGroup("join");
    QCOMPARE(cases.size(), joinCases);
    for (const QJsonValue value : cases) {
        const QJsonObject c = value.toObject();
        const bool sends = Hidden::sendsAtJoin(boolOf(c, "community"),
                                               managesAs(stringOf(c, "ourRole")),
                                               stateOf(at(c, "held")));
        QVERIFY2(sends == isName(stringOf(c, "expect"), "nowAndLater"), qPrintable(caseName(c)));
        QVERIFY2(sends || isName(stringOf(c, "expect"), "nothing"), qPrintable(caseName(c)));
    }
}

void TestAirGroupHiddenList::aSettersChangesGoAtMostOnceIn30SecondsTheLastOneAlone()
{
    const quint64 now = u64Of(at(vectors().value(QStringLiteral("constants")).toObject(), "now"));
    const QJsonArray cases = vectorGroup("changes");
    QCOMPARE(cases.size(), changeCases);
    for (const QJsonValue value : cases) {
        const QJsonObject c = value.toObject();
        Hidden::State held;
        if (!at(c, "heldSetAt").isNull() && !at(c, "heldSetAt").isUndefined()) {
            held.setAt = u64Of(at(c, "heldSetAt"));
        }
        Hidden::ChangePace pace;
        QStringList sends;
        for (const QJsonValue one : at(c, "changes").toArray()) {
            const qint64 offset = static_cast<qint64>(one.toArray().at(0).toDouble());
            const bool hidden = one.toArray().at(1).toDouble() == 1;
            // What waited goes first, at the end of its 30 s, before a change made after that end.
            const qint64 due = pace.dueAtMs();
            Hidden::State waited;
            if (pace.takeDue(offset * 1000, &waited)) {
                sends.append(QString::number(due / 1000) + QLatin1Char(' ')
                             + canonicalState(waited));
            }
            Hidden::State next;
            next.setAt = Hidden::setAtFor(held, now + static_cast<quint64>(offset));
            next.hidden = hidden;
            held = next;
            if (pace.change(offset * 1000, held)) {
                sends.append(QString::number(offset) + QLatin1Char(' ') + canonicalState(held));
            }
        }
        const qint64 due = pace.dueAtMs();
        Hidden::State last;
        if (pace.takeDue(std::numeric_limits<qint64>::max() / 2, &last)) {
            sends.append(QString::number(due / 1000) + QLatin1Char(' ') + canonicalState(last));
        }
        QVERIFY2(!pace.waits() && pace.dueAtMs() == -1, qPrintable(caseName(c)));
        QStringList expected;
        for (const QJsonValue send : at(c, "expect").toArray()) {
            const QJsonObject fields = send.toObject();
            expected.append(QString::number(int64Of(fields, "at")) + QLatin1Char(' ')
                            + canonicalState(stateOf(fields)));
        }
        QVERIFY2(sends == expected, qPrintable(caseName(c) + QStringLiteral(": ")
                                               + sends.join(QStringLiteral(", "))));
    }
}

void TestAirGroupHiddenList::theScreensShowWhatTheRoleAndTheStateSay()
{
    const QJsonArray cases = vectorGroup("view");
    QCOMPARE(cases.size(), viewCases);
    for (const QJsonValue value : cases) {
        const QJsonObject c = value.toObject();
        const QJsonObject expect = at(c, "expect").toObject();
        QVector<Hidden::Row> rows;
        for (const QJsonValue item : at(c, "rows").toArray()) {
            const QJsonObject fields = item.toObject();
            Hidden::Row row;
            row.key = stringOf(fields, "key");
            row.manager = managesAs(stringOf(fields, "role"));
            row.old = isName(stringOf(fields, "part"), "old");
            rows.append(row);
        }
        const Hidden::View view =
            Hidden::view(boolOf(c, "community"), managesAs(stringOf(c, "ourRole")),
                         stateOf(at(c, "held")), boolOf(c, "connected"), stringOf(c, "you"), rows,
                         stringsOf(at(c, "authors")));
        const QByteArray name = caseName(c).toUtf8();
        QVERIFY2(view.hidden == boolOf(expect, "hidden"), name.constData());
        QVERIFY2(view.list == stringsOf(at(expect, "list")), name.constData());
        QVERIFY2(view.oldHeading == boolOf(expect, "oldHeading"), name.constData());
        QVERIFY2(view.othersLine == boolOf(expect, "othersLine"), name.constData());
        QVERIFY2(view.mentions == stringsOf(at(expect, "mentions")), name.constData());
        QVERIFY2(view.contactsOffer == stringsOf(at(expect, "contactsOffer")), name.constData());
        QVERIFY2(view.peerLines == boolOf(expect, "peerLines"), name.constData());
        QStringList roleLines;
        for (const GroupRole role : view.roleLines) {
            roleLines.append(roleLineName(role));
        }
        QVERIFY2(roleLines == stringsOf(at(expect, "roleLines")), name.constData());
        QVERIFY2(view.ownLines == boolOf(expect, "ownLines"), name.constData());
        QVERIFY2(view.namedAuthors == stringsOf(at(expect, "namedAuthors")), name.constData());
        const QJsonValue control = at(expect, "control");
        QVERIFY2(view.controlOffered == control.isObject(), name.constData());
        if (control.isObject()) {
            QVERIFY2(view.controlEnabled == boolOf(control.toObject(), "enabled"),
                     name.constData());
            QVERIFY2(view.controlOn == boolOf(control.toObject(), "on"), name.constData());
        }
    }
}

/**
 * The rows the dossier lists (GroupHiddenList::shownMembers, on the members of Air::sortedRoster)
 * are those of the view, in their order: the founder, the moderators and you, by the role the list
 * knows each by.
 */
void TestAirGroupHiddenList::theListOfTheDossierKeepsTheRowsOfTheView()
{
    for (const QJsonValue value : vectorGroup("view")) {
        const QJsonObject c = value.toObject();
        const QString you = stringOf(c, "you").toUpper();
        QVector<GroupMember> members;
        int peer = 0;
        for (const QJsonValue item : at(c, "rows").toArray()) {
            const QJsonObject fields = item.toObject();
            GroupMember member;
            member.peerId = peer++;
            member.publicKey = stringOf(fields, "key").toUpper();
            member.role = roleOf(stringOf(fields, "role"));
            member.isSelf = member.publicKey == you;
            member.old = isName(stringOf(fields, "part"), "old");
            members.append(member);
        }
        const bool hidden = Hidden::hiddenFrom(boolOf(c, "community"),
                                               managesAs(stringOf(c, "ourRole")),
                                               stateOf(at(c, "held")));
        QStringList keys;
        for (const GroupMember& member : Hidden::shownMembers(members, hidden)) {
            keys.append(member.publicKey);
        }
        QVERIFY2(keys == stringsOf(at(at(c, "expect").toObject(), "list")),
                 qPrintable(caseName(c)));
    }
}

void TestAirGroupHiddenList::aLineOfTheLogIsKnownByItsWords()
{
    for (const Hidden::Line line : {Hidden::Line::Hid, Hidden::Line::Showed}) {
        QCOMPARE(Hidden::lineNamed(Hidden::lineKey(line)), line);
    }
    QCOMPARE(Hidden::lineKey(Hidden::Line::None), QString());
    QCOMPARE(Hidden::lineNamed(QString()), Hidden::Line::None);
    QCOMPARE(Hidden::lineNamed(QStringLiteral("hidden")), Hidden::Line::None);
}

void TestAirGroupHiddenList::aChangeWaitingIsDroppedWithItsGroup()
{
    Hidden::ChangePace pace;
    Hidden::State hidden;
    hidden.setAt = 100;
    hidden.hidden = true;
    QVERIFY(pace.change(0, hidden));
    Hidden::State shown;
    shown.setAt = 101;
    QVERIFY(!pace.change(1000, shown));
    QVERIFY(pace.waits());
    QCOMPARE(pace.dueAtMs(), Hidden::changeMs);
    Hidden::State due;
    QVERIFY(!pace.takeDue(Hidden::changeMs - 1, &due));
    pace.drop();
    QVERIFY(!pace.waits());
    QCOMPARE(pace.dueAtMs(), static_cast<qint64>(-1));
    QVERIFY(!pace.takeDue(Hidden::changeMs, &due));
    // A clock that went back sends at once, as the first change would.
    QVERIFY(pace.change(-5, shown));
}

/**
 * KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 22): a member's key is 64 ASCII
 * hexadecimal digits, in either case. Any other text, the empty one too, is nobody's and hides
 * nobody (GroupChatForm::hidesMember), as on iOS.
 */
void TestAirGroupHiddenList::aMemberKeyIs64HexDigitsAndNothingElse()
{
    const QString key = QStringLiteral("44").repeated(32);
    QVERIFY(Hidden::isMemberKey(key));
    QVERIFY(Hidden::isMemberKey(QStringLiteral("aB").repeated(32)));
    QVERIFY(Hidden::isMemberKey(QStringLiteral("0123456789ABCDEFabcdef").repeated(3).left(64)));
    const QStringList others{QString(),
                             QStringLiteral("../x"),
                             key.mid(1),
                             key + QStringLiteral("4"),
                             QStringLiteral("ZZ") + key.mid(2),
                             QStringLiteral(" ") + key.mid(1),
                             QString(QChar(0x0663)) + key.mid(1),
                             QString(QChar(0xFF21)) + key.mid(1)};
    for (const QString& other : others) {
        QVERIFY2(!Hidden::isMemberKey(other), qPrintable(other));
    }
}

QTEST_GUILESS_MAIN(TestAirGroupHiddenList)
#include "airgrouphiddenlist_test.moc"
