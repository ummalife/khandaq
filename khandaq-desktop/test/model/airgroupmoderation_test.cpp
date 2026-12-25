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

// KHANDAQ (task 51, GRP-33): the moderation of a group against the shared vectors of
// docs/GROUP-MODERATION.md section 16, read where the repository keeps them
// (tools/groups/group_moderation_vectors.json), never from a copy. Every case of every family
// that is an app's: the constants, the packets byte by byte and what is read from them, the
// entries taken and held, the time a writer sets, the digest, the limits, what a purge, a ban and
// a deletion keep out, the joins, the asks, the answers and their rates, a banned peer that joins,
// our own device removed or banned, the sheet, the member menu, the ban list and its order, and
// the founder's items. The founder's questions to its admins and its answers to why 07 are the
// founder's alone (rules 47 and 53). Each family has at least the cases the contract had when
// this test was written, and more if the file has more; each case is run to its last check, and
// a family or a field that the test does not know fails it, so that none is skipped unseen.

#include "src/model/air/airgroupmoderation.h"
#include "src/model/air/airmemberproof.h"

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QStringList>
#include <QtTest/QtTest>

#include <algorithm>
#include <limits>

#ifndef KHANDAQ_GROUP_MODERATION_VECTORS
#error "KHANDAQ_GROUP_MODERATION_VECTORS names the vectors of the contract (cmake/Testing.cmake)"
#endif

namespace Moderation = Air::GroupModeration;

namespace {
// The fewest cases of each family that is an app's: as the file had them for version 1 of the
// contract when this test was written, 235 in all. A family may have more.
constexpr int packetCases = 14;
constexpr int readCases = 37;
constexpr int takeCases = 24;
constexpr int mergeCases = 7;
constexpr int writeAtCases = 6;
constexpr int digestCases = 5;
constexpr int limitCases = 10;
constexpr int purgeCases = 4;
constexpr int historyCases = 28;
constexpr int joinCases = 7;
constexpr int askCases = 10;
constexpr int answerCases = 8;
constexpr int rateCases = 8;
constexpr int banJoinCases = 7;
constexpr int selfCases = 11;
constexpr int sheetCases = 17;
constexpr int menuCases = 12;
constexpr int banListCases = 5;
constexpr int bansCases = 2;
constexpr int wordCases = 13;

const char* const appFamilies[] = {"packets", "reads",   "take",    "merge", "writeAt",
                                   "digest",  "limits",  "purge",   "history", "join",
                                   "ask",     "answer",  "rate",    "banJoin", "self",
                                   "sheet",   "menu",    "banList", "bans",  "word"};
/** The founder's questions to its admins and its answers to why 07 (rules 47 and 53). */
const char* const founderFamilies[] = {"questions", "roleAsk"};

QJsonObject vectors()
{
    QFile file(QStringLiteral(KHANDAQ_GROUP_MODERATION_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

QJsonArray family(const char* name)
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

/** A flag of the vectors; one that a case leaves out is false. */
bool boolOf(const QJsonObject& object, const char* key)
{
    return at(object, key).toBool();
}

qint64 int64Of(const QJsonValue& value)
{
    return static_cast<qint64>(value.toDouble());
}

qint64 int64Of(const QJsonObject& object, const char* key)
{
    return int64Of(at(object, key));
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

QByteArray hexBytes(const QString& hex)
{
    return QByteArray::fromHex(hex.toLatin1());
}

QByteArray hexBytes(const QJsonObject& object, const char* key)
{
    return hexBytes(stringOf(object, key));
}

QString hexOf(const QByteArray& bytes)
{
    return QString::fromLatin1(bytes.toHex().toUpper());
}

QByteArray bytesOf(const quint8* bytes, int size)
{
    return QByteArray(reinterpret_cast<const char*>(bytes), size);
}

bool isName(const QString& value, const char* name)
{
    return value == QLatin1String(name);
}

QString caseName(const QJsonObject& c)
{
    return stringOf(c, "id");
}

/** What a check prints when it fails: the case, then what came instead. */
QString failure(const QString& id, const QString& what)
{
    return id + QStringLiteral(": ") + what;
}

/** The names of the fields that a test knows, given as one string, a space between two. */
QStringList fieldNames(const char* names)
{
    return QString::fromLatin1(names).split(QLatin1Char(' '));
}

/**
 * The fields of the constants. The test knows four that it does not check: questionSeconds and
 * roleAsksPerMinute, the founder's (rules 47 and 53), resultWords, the words of the screens, and
 * now, the time of the cases, which each case that needs a time gives as its own.
 */
const char* const constantFields =
    "magic version packets packets.entries packets.state headSize entrySize entriesPerPacket "
    "stateSize flagChange flagLast kinds kinds.ban kinds.unban kinds.purge kinds.deletion "
    "anchorKinds anchorKinds.none anchorKinds.text anchorKinds.file stateKinds stateKinds.state "
    "stateKinds.ask digestLabel emptyDigest clockSlackSeconds limitRegisters limitDeletions "
    "joinDelaySeconds joinJitterSeconds askWaitSeconds asksPerJoin answerPeerSeconds "
    "answersPerMinute founderAnswersPerMinute founderRemoveSeconds removeDelaySeconds "
    "removeJitterSeconds proofPrefix whys whys.word whys.roleAsk whys.result whySizes "
    "whySizes.word whySizes.roleAsk whySizes.result questionSeconds wordCheckSeconds "
    "roleAnswerSeconds roleAsksPerMinute toxRoles toxRoles.founder toxRoles.moderator "
    "toxRoles.user toxRoles.observer results results.* resultWords resultWords.* now";

/** The fields of what a receiver reads from a packet, in the families packets and reads. */
const char* const readFields =
    "read read.change read.last read.entries read.entries[].kind read.entries[].key "
    "read.entries[].at read.entries[].anchorKind read.entries[].anchor read.entries[].passedOver "
    "read.kind read.count read.digest read.why read.chatId read.admin read.member read.role "
    "read.nonce read.value read.result";

QString unknownField(const QJsonValue& value, const QString& path, const QStringList& known);

/**
 * The first field of an object that the test does not know, by its path: read.entries[].at is the
 * field at of an object in the array entries of the object read. "after.*" knows every field below
 * after, whose names are peers, not fields. Empty when the test knows every field.
 */
QString unknownField(const QJsonObject& object, const QString& path, const QStringList& known)
{
    if (known.contains(path + QStringLiteral(".*"))) {
        return QString();
    }
    const QStringList keys = object.keys();
    for (const QString& key : keys) {
        const QString field = path.isEmpty() ? key : path + QStringLiteral(".") + key;
        if (!known.contains(field)) {
            return field;
        }
        const QString inner = unknownField(object.value(key), field, known);
        if (!inner.isEmpty()) {
            return inner;
        }
    }
    return QString();
}

/** The same, below a value: the fields of an object, or of each item of an array. */
QString unknownField(const QJsonValue& value, const QString& path, const QStringList& known)
{
    if (value.isObject()) {
        return unknownField(value.toObject(), path, known);
    }
    // toArray() is empty for a value that is not an array.
    for (const QJsonValue item : value.toArray()) {
        const QString inner = unknownField(item, path + QStringLiteral("[]"), known);
        if (!inner.isEmpty()) {
            return inner;
        }
    }
    return QString();
}

/** What a case prints that has a field the test does not know; empty when it has none. */
QString unknownIn(const QJsonObject& c, const QStringList& known)
{
    const QString field = unknownField(c, QString(), known);
    if (field.isEmpty()) {
        return QString();
    }
    return failure(caseName(c), QStringLiteral("unknown field ") + field);
}

/** What a family prints that has fewer cases than the contract had when this test was written. */
QString fewer(const char* name, const QJsonArray& cases, int fewest)
{
    return QString::fromLatin1(name) + QStringLiteral(": ") + QString::number(cases.size())
           + QStringLiteral(" cases, ") + QString::number(fewest) + QStringLiteral(" at the least");
}

/** What a family prints that did not run each of its cases to its last check. */
QString notAllRun(const char* name, int ran, const QJsonArray& cases)
{
    return QString::fromLatin1(name) + QStringLiteral(": ") + QString::number(ran)
           + QStringLiteral(" of its ") + QString::number(cases.size())
           + QStringLiteral(" cases run");
}

/** A role of the vectors; "unknown" (toxcore does not know it yet), "left" and none are None. */
Moderation::Role roleOf(const QString& name)
{
    if (isName(name, "founder")) {
        return Moderation::Role::Founder;
    }
    if (isName(name, "moderator")) {
        return Moderation::Role::Moderator;
    }
    if (isName(name, "user")) {
        return Moderation::Role::Member;
    }
    if (isName(name, "observer")) {
        return Moderation::Role::Observer;
    }
    return Moderation::Role::None;
}

quint8 kindOf(const QString& name)
{
    if (isName(name, "ban")) {
        return Moderation::kindBan;
    }
    if (isName(name, "unban")) {
        return Moderation::kindUnban;
    }
    if (isName(name, "purge")) {
        return Moderation::kindPurge;
    }
    return isName(name, "deletion") ? Moderation::kindDeletion : 0;
}

Moderation::Way wayOf(const QString& name)
{
    if (isName(name, "live")) {
        return Moderation::Way::Live;
    }
    return isName(name, "held") ? Moderation::Way::Held : Moderation::Way::History;
}

/** What a message of the history family is; one that the case leaves out is a message. */
Moderation::What whatOf(const QString& name)
{
    if (isName(name, "file")) {
        return Moderation::What::File;
    }
    if (isName(name, "edit")) {
        return Moderation::What::Edit;
    }
    if (isName(name, "reaction")) {
        return Moderation::What::Reaction;
    }
    return isName(name, "delete") ? Moderation::What::Delete : Moderation::What::Message;
}

QStringList stringsOf(const QJsonValue& value)
{
    QStringList out;
    for (const QJsonValue item : value.toArray()) {
        out.append(item.toString());
    }
    return out;
}

/** An entry of the vectors by its 74 bytes in hex, unchecked. */
Moderation::Entry entryOf(const QString& hex)
{
    return Moderation::Entry::fromBytes(hexBytes(hex));
}

QStringList hexesOf(const QVector<Moderation::Entry>& entries)
{
    QStringList out;
    for (const Moderation::Entry& entry : entries) {
        out.append(entry.hex());
    }
    return out;
}

/** Offers each entry of held to the store; false once one is not taken. */
bool hold(const QJsonValue& held, Moderation::Store* store)
{
    for (const QJsonValue raw : held.toArray()) {
        if (!store->offer(entryOf(raw.toString())).taken()) {
            return false;
        }
    }
    return true;
}

/** The key of entry index of a fill: the two bytes of the index, big-endian, sixteen times. */
QByteArray fillKey(int index)
{
    QByteArray key;
    for (int i = 0; i < Moderation::keySize; i += 2) {
        key.append(static_cast<char>((index >> 8) & 0xFF));
        key.append(static_cast<char>(index & 0xFF));
    }
    return key;
}

QString yesNo(bool value)
{
    return value ? QStringLiteral("yes") : QStringLiteral("no");
}

QString nameOrNone(const QString& name)
{
    return name.isEmpty() ? QStringLiteral("none") : name;
}

QString passedOver(const Moderation::EntryRead& read)
{
    return QStringLiteral("passed over for ") + nameOrNone(Moderation::reasonName(read.reason));
}

/** What differs between an entry read and one of the vectors; empty when nothing does. */
QString entryDiffers(const Moderation::EntryRead& read, const QJsonObject& expect)
{
    if (expect.contains(QStringLiteral("passedOver"))) {
        if (read.ok()) {
            return QStringLiteral("read, not passed over");
        }
        const QString reason = Moderation::reasonName(read.reason);
        return reason == stringOf(expect, "passedOver") ? QString() : passedOver(read);
    }
    if (!read.ok()) {
        return passedOver(read);
    }
    const Moderation::Entry& e = read.entry;
    if (e.kind() != kindOf(stringOf(expect, "kind"))) {
        return QStringLiteral("kind ") + QString::number(e.kind());
    }
    if (e.keyHex() != stringOf(expect, "key")) {
        return QStringLiteral("key ") + e.keyHex();
    }
    if (e.at() != u64Of(at(expect, "at"))) {
        return QStringLiteral("at ") + QString::number(e.at());
    }
    if (e.anchorKind() != int64Of(expect, "anchorKind")) {
        return QStringLiteral("anchor kind ") + QString::number(e.anchorKind());
    }
    if (e.anchorHex() != stringOf(expect, "anchor")) {
        return QStringLiteral("anchor ") + e.anchorHex();
    }
    return QString();
}

/** What differs between a 02 6F read and the read of the vectors; empty when nothing does. */
QString entriesDiffer(const Moderation::EntriesRead& read, const QJsonObject& expect)
{
    if (read.dropped()) {
        return QStringLiteral("dropped for ") + Moderation::reasonName(read.reason);
    }
    if (read.change != boolOf(expect, "change")) {
        return QStringLiteral("change ") + yesNo(read.change);
    }
    if (read.last != boolOf(expect, "last")) {
        return QStringLiteral("last ") + yesNo(read.last);
    }
    const QJsonArray entries = at(expect, "entries").toArray();
    if (read.entries.size() != entries.size()) {
        return QStringLiteral("entries ") + QString::number(read.entries.size());
    }
    for (int i = 0; i < entries.size(); ++i) {
        const QString differs = entryDiffers(read.entries.at(i), entries.at(i).toObject());
        if (!differs.isEmpty()) {
            return QStringLiteral("entry ") + QString::number(i) + QStringLiteral(" ") + differs;
        }
    }
    return QString();
}

/** What differs between a 02 70 read and the read of the vectors; empty when nothing does. */
QString stateDiffers(const Moderation::StateRead& read, const QJsonObject& expect)
{
    if (read.dropped()) {
        return QStringLiteral("dropped for ") + Moderation::reasonName(read.reason);
    }
    const quint8 kind = isName(stringOf(expect, "kind"), "state") ? Moderation::stateKindState
                                                                  : Moderation::stateKindAsk;
    if (read.kind != kind) {
        return QStringLiteral("kind ") + QString::number(read.kind);
    }
    if (read.count != int64Of(expect, "count")) {
        return QStringLiteral("count ") + QString::number(read.count);
    }
    if (hexOf(read.digest) != stringOf(expect, "digest")) {
        return QStringLiteral("digest ") + hexOf(read.digest);
    }
    return QString();
}

/** What differs between a why 06, 07 or 08 read and the vectors' read; empty when nothing does. */
QString proofDiffers(const Moderation::ProofRead& read, const QJsonObject& expect)
{
    if (read.dropped()) {
        return QStringLiteral("dropped for ") + Moderation::reasonName(read.reason);
    }
    const QString why = stringOf(expect, "why");
    const quint8 number = isName(why, "word")      ? Moderation::whyWord
                          : isName(why, "roleAsk") ? Moderation::whyRoleAsk
                                                   : Moderation::whyResult;
    if (read.why != number) {
        return QStringLiteral("why ") + QString::number(read.why);
    }
    if (number != Moderation::whyResult && hexOf(read.chatId) != stringOf(expect, "chatId")) {
        return QStringLiteral("chat id ") + hexOf(read.chatId);
    }
    if (number == Moderation::whyWord) {
        if (read.admin != int64Of(expect, "admin")) {
            return QStringLiteral("admin ") + QString::number(read.admin);
        }
        return QString();
    }
    if (number == Moderation::whyRoleAsk) {
        if (hexOf(read.member) != stringOf(expect, "member")) {
            return QStringLiteral("member ") + hexOf(read.member);
        }
        if (read.role != int64Of(expect, "role")) {
            return QStringLiteral("role ") + QString::number(read.role);
        }
    }
    if (read.nonce != u64Of(at(expect, "nonce"))) {
        return QStringLiteral("nonce ") + QString::number(read.nonce);
    }
    if (number == Moderation::whyResult) {
        if (read.value != int64Of(expect, "value")) {
            return QStringLiteral("value ") + QString::number(read.value);
        }
        if (read.result() != stringOf(expect, "result")) {
            return QStringLiteral("result ") + read.result();
        }
    }
    return QString();
}

QStringList boxNames(const QVector<Moderation::Box>& boxes)
{
    QStringList out;
    for (const Moderation::Box box : boxes) {
        out.append(Moderation::boxName(box));
    }
    return out;
}

QStringList sendNames(const QVector<Moderation::Send>& sends)
{
    QStringList out;
    for (const Moderation::Send send : sends) {
        out.append(Moderation::sendName(send));
    }
    return out;
}

QString joined(const QStringList& names)
{
    return names.join(QStringLiteral(", "));
}
} // namespace

class TestAirGroupModeration : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void theConstantsAreTheContracts();
    void eachPacketIsBuiltByteByByteAndReadBack();
    void aPacketIsReadDroppedOrItsEntriesPassedOverByTheirBytes();
    void anEntryIsTakenAsRule14SaysInItsOrder();
    void entriesInAnyOrderComeToTheSameHeld();
    void aWriterSetsAtAfterWhatItHoldsForTheKey();
    void theDigestAndTheCountOfWhatIsHeld();
    void pastTheLimitsTheOldestGoesAndOfOneSecondTheGreaterBytes();
    void aPurgeTakesEveryMessageHeldAtTheMomentAndUpToItsTimeLate();
    void whatADeletionAPurgeOrABanKeepsOutLiveByHistoryAndFromAServe();
    void aManagerThatHoldsAnEntrySendsTheStateToAPeerThatJoins();
    void aJoinerAsksOneManagerAtATimeAndThreeAtMost();
    void anAnswerIsEveryEntryHeldInOrder18ToAPacketTheLastWithBit1();
    void asksAreAnsweredWithinTheirRatesAndOnlyAnAnsweredAskCounts();
    void aManagerSendsABannedPeerItsBanAndRemovesIt();
    void ourDeviceRemovedOrBannedLeavesAndStaysOut();
    void theSheetItsBoxesAndWhatContinueMakes();
    void theMemberMenuOffersBanOrUnban();
    void theRowBannedForAManagerWhileOneIsBanned();
    void theBanListShowsTheNewestBanFirstAndOfOneSecondTheSmallerKeyFirst();
    void theFoundersItemsWhileItsWordStandsAndWasChecked();
    void aPacketIsOursByItsHeadAlone();
    void anEntryGivesItsFieldsBackAndComparesAsItsBytes();
};

void TestAirGroupModeration::initTestCase()
{
    const QJsonObject all = vectors();
    QVERIFY2(!all.isEmpty(), "tools/groups/group_moderation_vectors.json was not read: "
                             KHANDAQ_GROUP_MODERATION_VECTORS);
    QCOMPARE(stringOf(all, "rule"), QStringLiteral("docs/GROUP-MODERATION.md"));
    QStringList known{QStringLiteral("rule"), QStringLiteral("constants")};
    for (const char* name : appFamilies) {
        known.append(QString::fromLatin1(name));
    }
    for (const char* name : founderFamilies) {
        known.append(QString::fromLatin1(name));
        QVERIFY2(!family(name).isEmpty(), name);
    }
    // A family that is neither the app's nor the founder's fails here, so that none is skipped;
    // each of the app's is run by its own test.
    for (const QString& key : all.keys()) {
        QVERIFY2(known.contains(key), qPrintable(QStringLiteral("unknown family ") + key));
    }
}

void TestAirGroupModeration::theConstantsAreTheContracts()
{
    const QJsonObject c = vectors().value(QStringLiteral("constants")).toObject();
    const QString unknown = unknownField(c, QString(), fieldNames(constantFields));
    QVERIFY2(unknown.isEmpty(), qPrintable(QStringLiteral("constants: unknown field ") + unknown));
    QCOMPARE(hexOf(bytesOf(Moderation::magic, Moderation::magicSize)), stringOf(c, "magic"));
    QCOMPARE(static_cast<int>(sizeof(Moderation::magic)), Moderation::magicSize);
    QCOMPARE(int64Of(c, "version"), static_cast<qint64>(Moderation::version));
    const QJsonObject packets = at(c, "packets").toObject();
    QCOMPARE(int64Of(packets, "entries"), static_cast<qint64>(Moderation::pktEntries));
    QCOMPARE(int64Of(packets, "state"), static_cast<qint64>(Moderation::pktState));
    QCOMPARE(int64Of(c, "headSize"), static_cast<qint64>(Moderation::entriesHeadSize));
    QCOMPARE(Moderation::entriesHeadSize, Moderation::headSize + 2);
    QCOMPARE(int64Of(c, "entrySize"), static_cast<qint64>(Moderation::entrySize));
    QCOMPARE(Moderation::entrySize, 1 + Moderation::keySize + 8 + 1 + Moderation::keySize);
    QCOMPARE(int64Of(c, "entriesPerPacket"), static_cast<qint64>(Moderation::entriesPerPacket));
    QCOMPARE(int64Of(c, "stateSize"), static_cast<qint64>(Moderation::stateSize));
    QCOMPARE(Moderation::stateSize, Moderation::headSize + 1 + 2 + Moderation::keySize);
    QCOMPARE(int64Of(c, "flagChange"), static_cast<qint64>(Moderation::flagChange));
    QCOMPARE(int64Of(c, "flagLast"), static_cast<qint64>(Moderation::flagLast));
    const QJsonObject kinds = at(c, "kinds").toObject();
    QCOMPARE(int64Of(kinds, "ban"), static_cast<qint64>(Moderation::kindBan));
    QCOMPARE(int64Of(kinds, "unban"), static_cast<qint64>(Moderation::kindUnban));
    QCOMPARE(int64Of(kinds, "purge"), static_cast<qint64>(Moderation::kindPurge));
    QCOMPARE(int64Of(kinds, "deletion"), static_cast<qint64>(Moderation::kindDeletion));
    const QJsonObject anchors = at(c, "anchorKinds").toObject();
    QCOMPARE(int64Of(anchors, "none"), static_cast<qint64>(Moderation::anchorNone));
    QCOMPARE(int64Of(anchors, "text"), static_cast<qint64>(Moderation::anchorText));
    QCOMPARE(int64Of(anchors, "file"), static_cast<qint64>(Moderation::anchorFile));
    const QJsonObject states = at(c, "stateKinds").toObject();
    QCOMPARE(int64Of(states, "state"), static_cast<qint64>(Moderation::stateKindState));
    QCOMPARE(int64Of(states, "ask"), static_cast<qint64>(Moderation::stateKindAsk));
    QCOMPARE(stringOf(c, "digestLabel"),
             QString::fromLatin1(Moderation::digestLabel, Moderation::digestLabelSize));
    QCOMPARE(static_cast<int>(sizeof(Moderation::digestLabel)), Moderation::digestLabelSize + 1);
    QCOMPARE(hexOf(Moderation::digest(QVector<Moderation::Entry>())), stringOf(c, "emptyDigest"));
    QCOMPARE(u64Of(at(c, "clockSlackSeconds")), Moderation::clockSlackSeconds);
    QCOMPARE(int64Of(c, "limitRegisters"), static_cast<qint64>(Moderation::limitRegisters));
    QCOMPARE(int64Of(c, "limitDeletions"), static_cast<qint64>(Moderation::limitDeletions));
    QCOMPARE(int64Of(c, "joinDelaySeconds"), Moderation::joinDelaySeconds);
    QCOMPARE(int64Of(c, "joinJitterSeconds"), Moderation::joinJitterSeconds);
    QCOMPARE(int64Of(c, "askWaitSeconds"), Moderation::askWaitSeconds);
    QCOMPARE(int64Of(c, "asksPerJoin"), static_cast<qint64>(Moderation::asksPerJoin));
    QCOMPARE(int64Of(c, "answerPeerSeconds"), Moderation::answerPeerSeconds);
    QCOMPARE(int64Of(c, "answersPerMinute"), static_cast<qint64>(Moderation::answersPerMinute));
    QCOMPARE(int64Of(c, "founderAnswersPerMinute"),
             static_cast<qint64>(Moderation::founderAnswersPerMinute));
    QCOMPARE(int64Of(c, "founderRemoveSeconds"), Moderation::founderRemoveSeconds);
    QCOMPARE(int64Of(c, "removeDelaySeconds"), Moderation::removeDelaySeconds);
    QCOMPARE(int64Of(c, "removeJitterSeconds"), Moderation::removeJitterSeconds);
    QCOMPARE(hexOf(bytesOf(Moderation::proofPrefix, Moderation::proofPrefixSize)),
             stringOf(c, "proofPrefix"));
    QCOMPARE(static_cast<int>(sizeof(Moderation::proofPrefix)), Moderation::proofPrefixSize);
    // Its first byte is the friend's packet of member proof (docs/DESIGN-group-member-proof.md).
    QCOMPARE(static_cast<int>(Moderation::proofPrefix[0]),
             static_cast<int>(Air::MemberProof::packetId));
    const QJsonObject whys = at(c, "whys").toObject();
    QCOMPARE(int64Of(whys, "word"), static_cast<qint64>(Moderation::whyWord));
    QCOMPARE(int64Of(whys, "roleAsk"), static_cast<qint64>(Moderation::whyRoleAsk));
    QCOMPARE(int64Of(whys, "result"), static_cast<qint64>(Moderation::whyResult));
    const QJsonObject sizes = at(c, "whySizes").toObject();
    QCOMPARE(int64Of(sizes, "word"), static_cast<qint64>(Moderation::wordSize));
    QCOMPARE(int64Of(sizes, "roleAsk"), static_cast<qint64>(Moderation::roleAskSize));
    QCOMPARE(int64Of(sizes, "result"), static_cast<qint64>(Moderation::resultSize));
    QCOMPARE(int64Of(c, "wordCheckSeconds"), Moderation::wordCheckSeconds);
    QCOMPARE(int64Of(c, "roleAnswerSeconds"), Moderation::roleAnswerSeconds);
    const QJsonObject roles = at(c, "toxRoles").toObject();
    QCOMPARE(int64Of(roles, "founder"), static_cast<qint64>(Moderation::toxRoleFounder));
    QCOMPARE(int64Of(roles, "moderator"), static_cast<qint64>(Moderation::toxRoleModerator));
    QCOMPARE(int64Of(roles, "user"), static_cast<qint64>(Moderation::toxRoleUser));
    QCOMPARE(int64Of(roles, "observer"), static_cast<qint64>(Moderation::toxRoleObserver));
    const QJsonObject results = at(c, "results").toObject();
    QCOMPARE(results.size(), Moderation::resultCount);
    for (int value = 0; value < Moderation::resultCount; ++value) {
        const QString key = QString::number(value).rightJustified(2, QLatin1Char('0'));
        QCOMPARE(Moderation::resultName(static_cast<quint8>(value)), results.value(key).toString());
    }
    QCOMPARE(Moderation::resultName(Moderation::resultNotInGroup), QStringLiteral("notInGroup"));
    QCOMPARE(Moderation::resultName(Moderation::resultRefused), QStringLiteral("refused"));
    QCOMPARE(Moderation::resultName(Moderation::resultTooMany), QStringLiteral("tooMany"));
    // A value past the table is read as refused (rule 57).
    QCOMPARE(Moderation::resultName(Moderation::resultCount), QStringLiteral("refused"));
    QCOMPARE(Moderation::resultName(0xFF), QStringLiteral("refused"));
    // The state of rule 24 goes 5 s at the least after a join, 11 at the most, whatever the draw.
    QCOMPARE(Moderation::stateDelayMs(-3), static_cast<qint64>(5000));
    QCOMPARE(Moderation::stateDelayMs(3250), static_cast<qint64>(8250));
    QCOMPARE(Moderation::stateDelayMs(40000), static_cast<qint64>(11000));
}

void TestAirGroupModeration::eachPacketIsBuiltByteByByteAndReadBack()
{
    const QJsonArray cases = family("packets");
    QVERIFY2(cases.size() >= packetCases, qPrintable(fewer("packets", cases, packetCases)));
    QStringList known = fieldNames("id fields fields.entries fields.flags fields.kind "
                                   "fields.count fields.digest fields.chatId fields.admin "
                                   "fields.member fields.role fields.nonce fields.result hex "
                                   "size");
    known.append(fieldNames(readFields));
    int ran = 0;
    for (const QJsonValue value : cases) {
        const QJsonObject c = value.toObject();
        const QString unknown = unknownIn(c, known);
        QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
        const QString id = caseName(c);
        const QJsonObject fields = at(c, "fields").toObject();
        const QJsonObject expect = at(c, "read").toObject();
        const bool entries = id.startsWith(QLatin1String("entries-"));
        const bool state =
            id.startsWith(QLatin1String("state-")) || id.startsWith(QLatin1String("ask-"));
        QByteArray built;
        if (entries) {
            QVector<Moderation::Entry> list;
            for (const QJsonValue raw : at(fields, "entries").toArray()) {
                list.append(entryOf(raw.toString()));
            }
            built = Moderation::entriesPacket(static_cast<quint8>(int64Of(fields, "flags")), list);
        } else if (state) {
            built = Moderation::statePacket(static_cast<quint8>(int64Of(fields, "kind")),
                                            static_cast<int>(int64Of(fields, "count")),
                                            hexBytes(fields, "digest"));
        } else if (id.startsWith(QLatin1String("word-"))) {
            built = Moderation::wordPacket(hexBytes(fields, "chatId"),
                                           static_cast<quint8>(int64Of(fields, "admin")));
        } else if (id.startsWith(QLatin1String("role-ask-"))) {
            built = Moderation::roleAskPacket(hexBytes(fields, "chatId"),
                                              hexBytes(fields, "member"),
                                              static_cast<quint8>(int64Of(fields, "role")),
                                              static_cast<quint32>(u64Of(at(fields, "nonce"))));
        } else {
            QVERIFY2(id.startsWith(QLatin1String("result-")), qPrintable(id));
            built = Moderation::resultPacket(static_cast<quint32>(u64Of(at(fields, "nonce"))),
                                             static_cast<quint8>(int64Of(fields, "result")));
        }
        const QString hex = hexOf(built);
        QVERIFY2(hex == stringOf(c, "hex"), qPrintable(failure(id, QStringLiteral("hex ") + hex)));
        QVERIFY2(built.size() == int64Of(c, "size"),
                 qPrintable(failure(id, QStringLiteral("size ") + QString::number(built.size()))));
        QString differs;
        if (entries || state) {
            QVERIFY2(Moderation::isOurs(built),
                     qPrintable(failure(id, QStringLiteral("not ours"))));
            differs = entries ? entriesDiffer(Moderation::readEntries(built), expect)
                              : stateDiffers(Moderation::readState(built), expect);
        } else {
            QVERIFY2(Moderation::isFounderPacket(built),
                     qPrintable(failure(id, QStringLiteral("not the founder's"))));
            differs = proofDiffers(Moderation::readProof(built), expect);
        }
        QVERIFY2(differs.isEmpty(), qPrintable(failure(id, differs)));
        ++ran;
    }
    QVERIFY2(ran == cases.size(), qPrintable(notAllRun("packets", ran, cases)));
}

void TestAirGroupModeration::aPacketIsReadDroppedOrItsEntriesPassedOverByTheirBytes()
{
    const QJsonArray cases = family("reads");
    QVERIFY2(cases.size() >= readCases, qPrintable(fewer("reads", cases, readCases)));
    QStringList known = fieldNames("id hex reason");
    known.append(fieldNames(readFields));
    int ran = 0;
    for (const QJsonValue value : cases) {
        const QJsonObject c = value.toObject();
        const QString unknown = unknownIn(c, known);
        QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
        const QString id = caseName(c);
        const QByteArray data = hexBytes(c, "hex");
        const QJsonObject expect = at(c, "read").toObject();
        // A case drops its packet for a reason, or reads it and has none.
        const bool dropped = at(c, "read").isNull();
        QVERIFY2(dropped != stringOf(c, "reason").isEmpty(), qPrintable(id));
        Moderation::Reason reason = Moderation::Reason::None;
        QString differs;
        if (id.startsWith(QLatin1String("entries-")) || id.startsWith(QLatin1String("entry-"))) {
            const Moderation::EntriesRead read = Moderation::readEntries(data);
            reason = read.reason;
            QVERIFY2(!read.dropped() || read.entries.isEmpty(),
                     qPrintable(failure(id, QStringLiteral("entries of a packet dropped"))));
            differs = dropped ? QString() : entriesDiffer(read, expect);
        } else if (id.startsWith(QLatin1String("state-"))) {
            const Moderation::StateRead read = Moderation::readState(data);
            reason = read.reason;
            differs = dropped ? QString() : stateDiffers(read, expect);
        } else {
            const Moderation::ProofRead read = Moderation::readProof(data);
            reason = read.reason;
            differs = dropped ? QString() : proofDiffers(read, expect);
        }
        if (dropped) {
            const QString name = Moderation::reasonName(reason);
            QVERIFY2(reason != Moderation::Reason::None,
                     qPrintable(failure(id, QStringLiteral("not dropped"))));
            QVERIFY2(name == stringOf(c, "reason"),
                     qPrintable(failure(id, QStringLiteral("dropped for ") + name)));
        }
        QVERIFY2(differs.isEmpty(), qPrintable(failure(id, differs)));
        ++ran;
    }
    QVERIFY2(ran == cases.size(), qPrintable(notAllRun("reads", ran, cases)));
}

void TestAirGroupModeration::anEntryIsTakenAsRule14SaysInItsOrder()
{
    const QJsonArray cases = family("take");
    QVERIFY2(cases.size() >= takeCases, qPrintable(fewer("take", cases, takeCases)));
    // targetListed says whether toxcore lists the key; targetRole is then toxcore's role,
    // else the one kept (rule 1), and the rule reads the role alone.
    const QStringList known = fieldNames("id senderRole senderKey targetRole targetListed hex "
                                         "now held expect expect.outcome expect.reason "
                                         "expect.gone");
    int ran = 0;
    for (const QJsonValue value : cases) {
        const QJsonObject c = value.toObject();
        const QString unknown = unknownIn(c, known);
        QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
        const QString id = caseName(c);
        const QJsonObject expect = at(c, "expect").toObject();
        Moderation::Store store;
        QVERIFY2(hold(at(c, "held"), &store), qPrintable(failure(id, QStringLiteral("held"))));
        const int before = store.count();
        const QByteArray raw = hexBytes(c, "hex");
        const Moderation::Taken out =
            Moderation::take(roleOf(stringOf(c, "senderRole")), stringOf(c, "senderKey"),
                             roleOf(stringOf(c, "targetRole")), raw, 0, u64Of(at(c, "now")),
                             &store);
        const QString outcome = Moderation::outcomeName(out.outcome);
        const QString reason = Moderation::reasonName(out.reason);
        QVERIFY2(outcome == stringOf(expect, "outcome"), qPrintable(failure(id, outcome)));
        QVERIFY2(reason == stringOf(expect, "reason"),
                 qPrintable(failure(id, QStringLiteral("reason ") + nameOrNone(reason))));
        QVERIFY2(out.gone.hex() == stringOf(expect, "gone"),
                 qPrintable(failure(id, QStringLiteral("gone ") + out.gone.hex())));
        if (out.taken()) {
            QVERIFY2(out.entry.hex() == hexOf(raw),
                     qPrintable(failure(id, QStringLiteral("entry ") + out.entry.hex())));
            QVERIFY2(store.entries().contains(out.entry),
                     qPrintable(failure(id, QStringLiteral("not held"))));
        } else {
            QVERIFY2(store.count() == before,
                     qPrintable(failure(id, QStringLiteral("held, not taken"))));
        }
        ++ran;
    }
    QVERIFY2(ran == cases.size(), qPrintable(notAllRun("take", ran, cases)));
}

void TestAirGroupModeration::entriesInAnyOrderComeToTheSameHeld()
{
    const QJsonArray cases = family("merge");
    QVERIFY2(cases.size() >= mergeCases, qPrintable(fewer("merge", cases, mergeCases)));
    const QStringList known = fieldNames("id orders expect expect.outcomes expect.held "
                                         "expect.count expect.digest");
    int ran = 0;
    for (const QJsonValue value : cases) {
        const QJsonObject c = value.toObject();
        const QString unknown = unknownIn(c, known);
        QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
        const QString id = caseName(c);
        const QJsonObject expect = at(c, "expect").toObject();
        const QJsonArray orders = at(c, "orders").toArray();
        const QJsonArray outcomes = at(expect, "outcomes").toArray();
        QVERIFY2(orders.size() == outcomes.size(), qPrintable(id));
        for (int o = 0; o < orders.size(); ++o) {
            const QString order = id + QStringLiteral(" order ") + QString::number(o);
            Moderation::Store store;
            QStringList got;
            for (const QJsonValue raw : orders.at(o).toArray()) {
                got.append(Moderation::outcomeName(store.offer(entryOf(raw.toString())).outcome));
            }
            const QString digest = hexOf(store.digest());
            QVERIFY2(got == stringsOf(outcomes.at(o)), qPrintable(failure(order, joined(got))));
            QVERIFY2(hexesOf(store.entries()) == stringsOf(at(expect, "held")),
                     qPrintable(failure(order, QStringLiteral("held"))));
            QVERIFY2(store.count() == int64Of(expect, "count"),
                     qPrintable(failure(order, QStringLiteral("count ")
                                                   + QString::number(store.count()))));
            QVERIFY2(digest == stringOf(expect, "digest"),
                     qPrintable(failure(order, QStringLiteral("digest ") + digest)));
        }
        ++ran;
    }
    QVERIFY2(ran == cases.size(), qPrintable(notAllRun("merge", ran, cases)));
}

void TestAirGroupModeration::aWriterSetsAtAfterWhatItHoldsForTheKey()
{
    const QJsonArray cases = family("writeAt");
    QVERIFY2(cases.size() >= writeAtCases, qPrintable(fewer("writeAt", cases, writeAtCases)));
    const QStringList known = fieldNames("id kind heldAt now expect");
    int ran = 0;
    for (const QJsonValue value : cases) {
        const QJsonObject c = value.toObject();
        const QString unknown = unknownIn(c, known);
        QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
        const QJsonValue held = at(c, "heldAt");
        const quint64 got = Moderation::writeAt(kindOf(stringOf(c, "kind")),
                                                held.isNull() ? 0 : u64Of(held),
                                                u64Of(at(c, "now")));
        QVERIFY2(got == u64Of(at(c, "expect")),
                 qPrintable(failure(caseName(c), QString::number(got))));
        ++ran;
    }
    QVERIFY2(ran == cases.size(), qPrintable(notAllRun("writeAt", ran, cases)));
}

void TestAirGroupModeration::theDigestAndTheCountOfWhatIsHeld()
{
    const QJsonArray cases = family("digest");
    QVERIFY2(cases.size() >= digestCases, qPrintable(fewer("digest", cases, digestCases)));
    const QStringList known = fieldNames("id entries expect expect.count expect.digest "
                                         "expect.preimage");
    int ran = 0;
    for (const QJsonValue value : cases) {
        const QJsonObject c = value.toObject();
        const QString unknown = unknownIn(c, known);
        QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
        const QString id = caseName(c);
        const QJsonObject expect = at(c, "expect").toObject();
        Moderation::Store store;
        QVERIFY2(hold(at(c, "entries"), &store), qPrintable(failure(id, QStringLiteral("held"))));
        const QString digest = hexOf(store.digest());
        QVERIFY2(store.count() == int64Of(expect, "count"),
                 qPrintable(failure(id, QStringLiteral("count ")
                                            + QString::number(store.count()))));
        QVERIFY2(digest == stringOf(expect, "digest"),
                 qPrintable(failure(id, QStringLiteral("digest ") + digest)));
        QString preimage = hexOf(QByteArray(Moderation::digestLabel, Moderation::digestLabelSize));
        for (const Moderation::Entry& one : store.entries()) {
            preimage += one.hex();
        }
        QVERIFY2(preimage == stringOf(expect, "preimage"),
                 qPrintable(failure(id, QStringLiteral("preimage"))));
        // Of entries that are all held, the digest in the order they came is the same: they are
        // sorted first.
        QVector<Moderation::Entry> came;
        for (const QJsonValue raw : at(c, "entries").toArray()) {
            came.append(entryOf(raw.toString()));
        }
        QVERIFY2(came.size() != store.count() || Moderation::digest(came) == store.digest(),
                 qPrintable(failure(id, QStringLiteral("the digest of the order they came"))));
        ++ran;
    }
    QVERIFY2(ran == cases.size(), qPrintable(notAllRun("digest", ran, cases)));
}

void TestAirGroupModeration::pastTheLimitsTheOldestGoesAndOfOneSecondTheGreaterBytes()
{
    const QJsonArray cases = family("limits");
    QVERIFY2(cases.size() >= limitCases, qPrintable(fewer("limits", cases, limitCases)));
    const QStringList known = fieldNames("id fill fill[].kind fill[].count fill[].atFrom "
                                         "fill[].atStep comes expect expect.steps "
                                         "expect.steps[].outcome expect.steps[].gone "
                                         "expect.count expect.digest");
    int ran = 0;
    for (const QJsonValue value : cases) {
        const QJsonObject c = value.toObject();
        const QString unknown = unknownIn(c, known);
        QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
        const QString id = caseName(c);
        const QJsonObject expect = at(c, "expect").toObject();
        Moderation::Store store;
        for (const QJsonValue spec : at(c, "fill").toArray()) {
            const QJsonObject s = spec.toObject();
            const quint8 kind = static_cast<quint8>(int64Of(s, "kind"));
            for (int index = 1; index <= int64Of(s, "count"); ++index) {
                const quint64 when = u64Of(at(s, "atFrom"))
                                     + u64Of(at(s, "atStep")) * static_cast<quint64>(index);
                const QByteArray key = fillKey(index);
                const Moderation::Entry one =
                    kind == Moderation::kindDeletion
                        ? Moderation::Entry::deletionOfText(key, when, static_cast<quint32>(index))
                        : Moderation::Entry::of(kind, key, when, Moderation::anchorNone,
                                                QByteArray(Moderation::keySize, '\0'));
                QVERIFY2(store.offer(one).taken(),
                         qPrintable(failure(id, QStringLiteral("fill ") + QString::number(index))));
            }
        }
        const QStringList comes = stringsOf(at(c, "comes"));
        const QJsonArray steps = at(expect, "steps").toArray();
        QVERIFY2(comes.size() == steps.size(), qPrintable(id));
        for (int i = 0; i < comes.size(); ++i) {
            const QString step = id + QStringLiteral(" step ") + QString::number(i);
            const Moderation::Offer offer = store.offer(entryOf(comes.at(i)));
            const QJsonObject expected = steps.at(i).toObject();
            const QString outcome = Moderation::outcomeName(offer.outcome);
            QVERIFY2(outcome == stringOf(expected, "outcome"), qPrintable(failure(step, outcome)));
            QVERIFY2(offer.gone.hex() == stringOf(expected, "gone"),
                     qPrintable(failure(step, QStringLiteral("gone ") + offer.gone.hex())));
        }
        const QString digest = hexOf(store.digest());
        QVERIFY2(store.count() == int64Of(expect, "count"),
                 qPrintable(failure(id, QStringLiteral("count ")
                                            + QString::number(store.count()))));
        QVERIFY2(digest == stringOf(expect, "digest"),
                 qPrintable(failure(id, QStringLiteral("digest ") + digest)));
        ++ran;
    }
    QVERIFY2(ran == cases.size(), qPrintable(notAllRun("limits", ran, cases)));
}

void TestAirGroupModeration::aPurgeTakesEveryMessageHeldAtTheMomentAndUpToItsTimeLate()
{
    const QJsonArray cases = family("purge");
    QVERIFY2(cases.size() >= purgeCases, qPrintable(fewer("purge", cases, purgeCases)));
    const QStringList known = fieldNames("id key at moment messages messages[].author "
                                         "messages[].time messages[].id expect");
    int ran = 0;
    for (const QJsonValue value : cases) {
        const QJsonObject c = value.toObject();
        const QString unknown = unknownIn(c, known);
        QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
        QStringList taken;
        for (const QJsonValue m : at(c, "messages").toArray()) {
            const QJsonObject message = m.toObject();
            if (Moderation::purgeTakes(stringOf(c, "key"), u64Of(at(c, "at")), boolOf(c, "moment"),
                                       stringOf(message, "author"), u64Of(at(message, "time")))) {
                taken.append(QString::number(int64Of(message, "id")));
            }
        }
        QStringList expect;
        for (const QJsonValue one : at(c, "expect").toArray()) {
            expect.append(QString::number(int64Of(one)));
        }
        QVERIFY2(taken == expect,
                 qPrintable(failure(caseName(c), QStringLiteral("takes ") + joined(taken))));
        ++ran;
    }
    QVERIFY2(ran == cases.size(), qPrintable(notAllRun("purge", ran, cases)));
}

void TestAirGroupModeration::whatADeletionAPurgeOrABanKeepsOutLiveByHistoryAndFromAServe()
{
    const QJsonArray cases = family("history");
    QVERIFY2(cases.size() >= historyCases, qPrintable(fewer("history", cases, historyCases)));
    const QStringList known = fieldNames("id held message message.author message.anchorKind "
                                         "message.anchor message.way message.what message.time "
                                         "now expect expect.admitted expect.reason");
    int ran = 0;
    for (const QJsonValue value : cases) {
        const QJsonObject c = value.toObject();
        const QString unknown = unknownIn(c, known);
        QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
        const QString id = caseName(c);
        const QJsonObject m = at(c, "message").toObject();
        const QJsonObject expect = at(c, "expect").toObject();
        Moderation::Store store;
        QVERIFY2(hold(at(c, "held"), &store), qPrintable(failure(id, QStringLiteral("held"))));
        const quint8 anchorKind = m.contains(QStringLiteral("anchorKind"))
                                      ? static_cast<quint8>(int64Of(m, "anchorKind"))
                                      : Moderation::anchorNone;
        const Moderation::Admit admit =
            Moderation::admits(store, stringOf(m, "author"), anchorKind, hexBytes(m, "anchor"),
                               wayOf(stringOf(m, "way")), whatOf(stringOf(m, "what")),
                               u64Of(at(m, "time")), u64Of(at(c, "now")));
        const QString keptOut = Moderation::keptOutName(admit.keptOut);
        QVERIFY2(admit.admitted == boolOf(expect, "admitted"),
                 qPrintable(failure(id, QStringLiteral("admitted ") + yesNo(admit.admitted))));
        QVERIFY2(keptOut == stringOf(expect, "reason"),
                 qPrintable(failure(id, QStringLiteral("kept out by ") + nameOrNone(keptOut))));
        ++ran;
    }
    QVERIFY2(ran == cases.size(), qPrintable(notAllRun("history", ran, cases)));
}

void TestAirGroupModeration::aManagerThatHoldsAnEntrySendsTheStateToAPeerThatJoins()
{
    const QJsonArray cases = family("join");
    QVERIFY2(cases.size() >= joinCases, qPrintable(fewer("join", cases, joinCases)));
    // event is a join, or an observer made a member: rule 24 is the same for both.
    const QStringList known = fieldNames("id event ourRole held peerRole expect");
    int ran = 0;
    for (const QJsonValue value : cases) {
        const QJsonObject c = value.toObject();
        const QString unknown = unknownIn(c, known);
        QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
        const QString id = caseName(c);
        const QString expect = stringOf(c, "expect");
        QVERIFY2(isName(expect, "state") || isName(expect, "nothing"), qPrintable(id));
        const bool sends = Moderation::sendsState(roleOf(stringOf(c, "ourRole")),
                                                  static_cast<int>(int64Of(c, "held")),
                                                  roleOf(stringOf(c, "peerRole")));
        QVERIFY2(sends == isName(expect, "state"),
                 qPrintable(failure(id, sends ? QStringLiteral("state")
                                              : QStringLiteral("nothing"))));
        ++ran;
    }
    QVERIFY2(ran == cases.size(), qPrintable(notAllRun("join", ran, cases)));
}

void TestAirGroupModeration::aJoinerAsksOneManagerAtATimeAndThreeAtMost()
{
    const QJsonArray cases = family("ask");
    QVERIFY2(cases.size() >= askCases, qPrintable(fewer("ask", cases, askCases)));
    const QStringList known = fieldNames("id states after after.* ours expect");
    int ran = 0;
    for (const QJsonValue value : cases) {
        const QJsonObject c = value.toObject();
        const QString unknown = unknownIn(c, known);
        QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
        const QString id = caseName(c);
        Moderation::Asks asks;
        asks.joined();
        for (const QJsonValue s : at(c, "states").toArray()) {
            const QJsonArray state = s.toArray();
            asks.stateCame(state.at(0).toString(), roleOf(state.at(1).toString()),
                           state.at(2).toString());
        }
        const QJsonObject after = at(c, "after").toObject();
        QString current = stringOf(c, "ours");
        QStringList asked;
        for (QString peer = asks.next(current); !peer.isEmpty(); peer = asks.next(current)) {
            asked.append(peer);
            QVERIFY2(asked.size() <= Moderation::asksPerJoin,
                     qPrintable(failure(id, QStringLiteral("asks ") + joined(asked))));
            QVERIFY2(asks.waiting() == peer,
                     qPrintable(failure(id, QStringLiteral("waits for ") + asks.waiting())));
            // One at a time: nothing else while the answer waits.
            QVERIFY2(asks.next(QStringLiteral("anything else")).isEmpty(),
                     qPrintable(failure(id, QStringLiteral("a second ask"))));
            if (after.contains(peer)) {
                current = after.value(peer).toString();
            }
            asks.ended(peer);
        }
        QVERIFY2(asked == stringsOf(at(c, "expect")),
                 qPrintable(failure(id, QStringLiteral("asks ") + joined(asked))));
        ++ran;
    }
    QVERIFY2(ran == cases.size(), qPrintable(notAllRun("ask", ran, cases)));
}

void TestAirGroupModeration::anAnswerIsEveryEntryHeldInOrder18ToAPacketTheLastWithBit1()
{
    const QJsonArray cases = family("answer");
    QVERIFY2(cases.size() >= answerCases, qPrintable(fewer("answer", cases, answerCases)));
    const QStringList known = fieldNames("id entries held hex expect expect[].n expect[].flags");
    int ran = 0;
    for (const QJsonValue value : cases) {
        const QJsonObject c = value.toObject();
        const QString unknown = unknownIn(c, known);
        QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
        const QString id = caseName(c);
        QVector<Moderation::Entry> held;
        if (c.contains(QStringLiteral("entries"))) {
            for (const QJsonValue raw : at(c, "entries").toArray()) {
                held.append(entryOf(raw.toString()));
            }
        } else {
            for (int index = 1; index <= int64Of(c, "held"); ++index) {
                const quint64 when = 1766361600ULL - static_cast<quint64>(index);
                held.append(Moderation::Entry::ban(fillKey(index), when));
            }
        }
        QVERIFY2(held.size() == int64Of(c, "held"), qPrintable(id));
        const QVector<QByteArray> packets = Moderation::answerPackets(held);
        const QJsonArray expect = at(c, "expect").toArray();
        QVERIFY2(packets.size() == expect.size(),
                 qPrintable(failure(id, QStringLiteral("packets ")
                                            + QString::number(packets.size()))));
        QVector<Moderation::Entry> sent;
        for (int i = 0; i < packets.size(); ++i) {
            const QString packet = id + QStringLiteral(" packet ") + QString::number(i);
            const QByteArray& p = packets.at(i);
            const QJsonObject shape = expect.at(i).toObject();
            const Moderation::EntriesRead read = Moderation::readEntries(p);
            const int flags = p.size() > 8 ? static_cast<quint8>(p.at(8)) : -1;
            QVERIFY2(!read.dropped(), qPrintable(failure(packet, QStringLiteral("dropped"))));
            QVERIFY2(read.entries.size() == int64Of(shape, "n"),
                     qPrintable(failure(packet, QStringLiteral("n ")
                                                    + QString::number(read.entries.size()))));
            QVERIFY2(flags == int64Of(shape, "flags"),
                     qPrintable(failure(packet, QStringLiteral("flags ")
                                                    + QString::number(flags))));
            for (const Moderation::EntryRead& one : read.entries) {
                sent.append(one.entry);
            }
            if (c.contains(QStringLiteral("hex"))) {
                QVERIFY2(hexOf(p) == at(c, "hex").toArray().at(i).toString(),
                         qPrintable(failure(packet, QStringLiteral("hex ") + hexOf(p))));
            }
        }
        QVector<Moderation::Entry> sorted = held;
        std::sort(sorted.begin(), sorted.end());
        QVERIFY2(sent == sorted, qPrintable(failure(id, QStringLiteral("the entries sent"))));
        ++ran;
    }
    QVERIFY2(ran == cases.size(), qPrintable(notAllRun("answer", ran, cases)));
}

void TestAirGroupModeration::asksAreAnsweredWithinTheirRatesAndOnlyAnAnsweredAskCounts()
{
    const QJsonArray cases = family("rate");
    QVERIFY2(cases.size() >= rateCases, qPrintable(fewer("rate", cases, rateCases)));
    const QStringList known = fieldNames("id ourRole communityFounder asks expect");
    int ran = 0;
    for (const QJsonValue value : cases) {
        const QJsonObject c = value.toObject();
        const QString unknown = unknownIn(c, known);
        QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
        const Moderation::Role ourRole = roleOf(stringOf(c, "ourRole"));
        Moderation::AnswerPace pace(boolOf(c, "communityFounder"));
        QStringList got;
        for (const QJsonValue a : at(c, "asks").toArray()) {
            const QJsonArray ask = a.toArray();
            got.append(yesNo(pace.answer(ourRole, ask.at(0).toString(), int64Of(ask.at(1)) * 1000,
                                         ask.at(2).toBool())));
        }
        QStringList expect;
        for (const QJsonValue one : at(c, "expect").toArray()) {
            expect.append(yesNo(one.toBool()));
        }
        QVERIFY2(got == expect,
                 qPrintable(failure(caseName(c), got.join(QStringLiteral(" ")))));
        ++ran;
    }
    QVERIFY2(ran == cases.size(), qPrintable(notAllRun("rate", ran, cases)));
}

void TestAirGroupModeration::aManagerSendsABannedPeerItsBanAndRemovesIt()
{
    const QJsonArray cases = family("banJoin");
    QVERIFY2(cases.size() >= banJoinCases, qPrintable(fewer("banJoin", cases, banJoinCases)));
    const QStringList known = fieldNames("id ourRole banned peerRole expect expect.send "
                                         "expect.remove expect.remove.after expect.remove.jitter");
    int ran = 0;
    for (const QJsonValue value : cases) {
        const QJsonObject c = value.toObject();
        const QString unknown = unknownIn(c, known);
        QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
        const QString id = caseName(c);
        const Moderation::BanJoin out =
            Moderation::banJoin(roleOf(stringOf(c, "ourRole")), boolOf(c, "banned"),
                                roleOf(stringOf(c, "peerRole")));
        const QJsonValue expect = at(c, "expect");
        if (expect.isNull()) {
            QVERIFY2(!out.acts, qPrintable(failure(id, QStringLiteral("acts"))));
            ++ran;
            continue;
        }
        QVERIFY2(out.acts, qPrintable(failure(id, QStringLiteral("no action"))));
        const QJsonObject x = expect.toObject();
        const QJsonObject remove = at(x, "remove").toObject();
        QVERIFY2(sendNames(out.sends) == stringsOf(at(x, "send")),
                 qPrintable(failure(id, QStringLiteral("sends ") + joined(sendNames(out.sends)))));
        QVERIFY2(out.afterSeconds == int64Of(remove, "after"),
                 qPrintable(failure(id, QStringLiteral("after ")
                                            + QString::number(out.afterSeconds))));
        QVERIFY2(out.jitterSeconds == int64Of(remove, "jitter"),
                 qPrintable(failure(id, QStringLiteral("jitter ")
                                            + QString::number(out.jitterSeconds))));
        QVERIFY2(out.removeDelayMs(-1) == out.afterSeconds * 1000,
                 qPrintable(failure(id, QStringLiteral("the delay of a draw below 0"))));
        QVERIFY2(out.removeDelayMs(99000) == (out.afterSeconds + out.jitterSeconds) * 1000,
                 qPrintable(failure(id, QStringLiteral("the delay of a draw past the jitter"))));
        ++ran;
    }
    QVERIFY2(ran == cases.size(), qPrintable(notAllRun("banJoin", ran, cases)));
}

void TestAirGroupModeration::ourDeviceRemovedOrBannedLeavesAndStaysOut()
{
    const QJsonArray cases = family("self");
    QVERIFY2(cases.size() >= selfCases, qPrintable(fewer("self", cases, selfCases)));
    // community: our device removed from Khandaq Community, which is not joined again by itself
    // either (rule 41), so the rules give the same.
    const QStringList known = fieldNames("id ourKey event senderRole ourRole deleted community "
                                         "expect expect.leave expect.line expect.joinAgain "
                                         "expect.byItself");
    int ran = 0;
    for (const QJsonValue value : cases) {
        const QJsonObject c = value.toObject();
        const QString unknown = unknownIn(c, known);
        QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
        const QString id = caseName(c);
        const Moderation::SelfOutcome out =
            Moderation::selfOutcome(boolOf(c, "ourKey"), isName(stringOf(c, "event"), "kick"),
                                    roleOf(stringOf(c, "senderRole")),
                                    roleOf(stringOf(c, "ourRole")), boolOf(c, "deleted"));
        const QJsonObject expect = at(c, "expect").toObject();
        const QString line = Moderation::lineName(out.line);
        const QString joinAgain = Moderation::joinAgainName(out.joinAgain);
        QVERIFY2(out.leave == boolOf(expect, "leave"),
                 qPrintable(failure(id, QStringLiteral("leave ") + yesNo(out.leave))));
        QVERIFY2(line == stringOf(expect, "line"),
                 qPrintable(failure(id, QStringLiteral("line ") + nameOrNone(line))));
        QVERIFY2(joinAgain == stringOf(expect, "joinAgain"),
                 qPrintable(failure(id, QStringLiteral("join again ") + nameOrNone(joinAgain))));
        // Comes back by itself: said only of a device that leaves, and then never (Q4).
        const QJsonValue byItself = at(expect, "byItself");
        QVERIFY2(byItself.isNull() ? !out.leave : out.byItself == byItself.toBool(),
                 qPrintable(failure(id, QStringLiteral("by itself ") + yesNo(out.byItself))));
        ++ran;
    }
    QVERIFY2(ran == cases.size(), qPrintable(notAllRun("self", ran, cases)));
}

void TestAirGroupModeration::theSheetItsBoxesAndWhatContinueMakes()
{
    const QJsonArray cases = family("sheet");
    QVERIFY2(cases.size() >= sheetCases, qPrintable(fewer("sheet", cases, sheetCases)));
    const QStringList known = fieldNames("id connected ourRole messages messages[].author "
                                         "messages[].role messages[].listed messages[].named "
                                         "messages[].private expect expect.title expect.boxes "
                                         "expect.deletions expect.own expect.authors");
    int ran = 0;
    for (const QJsonValue value : cases) {
        const QJsonObject c = value.toObject();
        const QString unknown = unknownIn(c, known);
        QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
        const QString id = caseName(c);
        QVector<Moderation::SheetMessage> messages;
        for (const QJsonValue item : at(c, "messages").toArray()) {
            const QJsonObject m = item.toObject();
            if (isName(stringOf(m, "author"), "us")) {
                messages.append(Moderation::SheetMessage::ours(boolOf(m, "named")));
                continue;
            }
            Moderation::SheetMessage one;
            one.author = stringOf(m, "author");
            one.role = roleOf(stringOf(m, "role"));
            one.listed = boolOf(m, "listed");
            one.named = boolOf(m, "named");
            one.isPrivate = boolOf(m, "private");
            messages.append(one);
        }
        const Moderation::Sheet out =
            Moderation::sheet(boolOf(c, "connected"), roleOf(stringOf(c, "ourRole")), messages);
        const QJsonValue expect = at(c, "expect");
        if (expect.isString()) {
            QVERIFY2(isName(expect.toString(), "question"), qPrintable(id));
            QVERIFY2(!out.shown, qPrintable(failure(id, QStringLiteral("the sheet"))));
            ++ran;
            continue;
        }
        const QJsonObject x = expect.toObject();
        QVERIFY2(out.shown, qPrintable(failure(id, QStringLiteral("the question"))));
        QVERIFY2(out.several == isName(stringOf(x, "title"), "several"),
                 qPrintable(failure(id, QStringLiteral("several ") + yesNo(out.several))));
        QVERIFY2(boxNames(out.boxes) == stringsOf(at(x, "boxes")),
                 qPrintable(failure(id, QStringLiteral("boxes ") + joined(boxNames(out.boxes)))));
        QVERIFY2(out.deletions == int64Of(x, "deletions"),
                 qPrintable(failure(id, QStringLiteral("deletions ")
                                            + QString::number(out.deletions))));
        QVERIFY2(out.own == int64Of(x, "own"),
                 qPrintable(failure(id, QStringLiteral("own ") + QString::number(out.own))));
        QVERIFY2(out.authors == stringsOf(at(x, "authors")),
                 qPrintable(failure(id, QStringLiteral("authors ") + joined(out.authors))));
        ++ran;
    }
    QVERIFY2(ran == cases.size(), qPrintable(notAllRun("sheet", ran, cases)));
}

void TestAirGroupModeration::theMemberMenuOffersBanOrUnban()
{
    const QJsonArray cases = family("menu");
    QVERIFY2(cases.size() >= menuCases, qPrintable(fewer("menu", cases, menuCases)));
    // listed: whether toxcore lists the member; rule 43 asks that its key be known, listed or not.
    const QStringList known = fieldNames("id self banned connected keyKnown listed ourRole "
                                         "targetRole expect");
    int ran = 0;
    for (const QJsonValue value : cases) {
        const QJsonObject c = value.toObject();
        const QString unknown = unknownIn(c, known);
        QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
        const Moderation::Item item =
            Moderation::menu(boolOf(c, "self"), boolOf(c, "banned"), boolOf(c, "connected"),
                             boolOf(c, "keyKnown"), roleOf(stringOf(c, "ourRole")),
                             roleOf(stringOf(c, "targetRole")));
        const QString name = Moderation::itemName(item);
        QVERIFY2(name == stringOf(c, "expect"), qPrintable(failure(caseName(c), nameOrNone(name))));
        ++ran;
    }
    QVERIFY2(ran == cases.size(), qPrintable(notAllRun("menu", ran, cases)));
}

void TestAirGroupModeration::theRowBannedForAManagerWhileOneIsBanned()
{
    const QJsonArray cases = family("banList");
    QVERIFY2(cases.size() >= banListCases, qPrintable(fewer("banList", cases, banListCases)));
    const QStringList known = fieldNames("id ourRole banned expect");
    int ran = 0;
    for (const QJsonValue value : cases) {
        const QJsonObject c = value.toObject();
        const QString unknown = unknownIn(c, known);
        QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
        const int row = Moderation::banListRow(roleOf(stringOf(c, "ourRole")),
                                               static_cast<int>(int64Of(c, "banned")));
        const QJsonValue expect = at(c, "expect");
        QVERIFY2(row == (expect.isNull() ? 0 : int64Of(expect)),
                 qPrintable(failure(caseName(c), QString::number(row))));
        ++ran;
    }
    QVERIFY2(ran == cases.size(), qPrintable(notAllRun("banList", ran, cases)));
}

void TestAirGroupModeration::theBanListShowsTheNewestBanFirstAndOfOneSecondTheSmallerKeyFirst()
{
    const QJsonArray cases = family("bans");
    QVERIFY2(cases.size() >= bansCases, qPrintable(fewer("bans", cases, bansCases)));
    const QStringList known = fieldNames("id held expect");
    int ran = 0;
    for (const QJsonValue value : cases) {
        const QJsonObject c = value.toObject();
        const QString unknown = unknownIn(c, known);
        QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
        const QString id = caseName(c);
        Moderation::Store store;
        QVERIFY2(hold(at(c, "held"), &store), qPrintable(failure(id, QStringLiteral("held"))));
        QStringList keys;
        for (const Moderation::Entry& ban : store.bans()) {
            keys.append(ban.keyHex());
        }
        QVERIFY2(keys == stringsOf(at(c, "expect")), qPrintable(failure(id, joined(keys))));
        ++ran;
    }
    QVERIFY2(ran == cases.size(), qPrintable(notAllRun("bans", ran, cases)));
}

void TestAirGroupModeration::theFoundersItemsWhileItsWordStandsAndWasChecked()
{
    const QJsonArray cases = family("word");
    QVERIFY2(cases.size() >= wordCases, qPrintable(fewer("word", cases, wordCases)));
    const QStringList known = fieldNames("id admin proof ourRole self listed targetRole expect");
    int ran = 0;
    for (const QJsonValue value : cases) {
        const QJsonObject c = value.toObject();
        const QString unknown = unknownIn(c, known);
        QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
        const Moderation::Item item =
            Moderation::founderItem(int64Of(c, "admin") == 1, isName(stringOf(c, "proof"), "yes"),
                                    roleOf(stringOf(c, "ourRole")), boolOf(c, "self"),
                                    boolOf(c, "listed"), roleOf(stringOf(c, "targetRole")));
        const QString name = Moderation::itemName(item);
        QVERIFY2(name == stringOf(c, "expect"), qPrintable(failure(caseName(c), nameOrNone(name))));
        ++ran;
    }
    QVERIFY2(ran == cases.size(), qPrintable(notAllRun("word", ran, cases)));
}

/**
 * The callbacks hand every 02 6F and 02 70 to the readers, and every why 06 to 08 of packet 162,
 * by the head alone: the readers say why they drop one.
 */
void TestAirGroupModeration::aPacketIsOursByItsHeadAlone()
{
    QVERIFY(Moderation::isOurs(hexBytes(QStringLiteral("667788113435026F"))));
    QVERIFY(Moderation::isOurs(hexBytes(QStringLiteral("6677881134350270"))));
    QVERIFY(!Moderation::isOurs(hexBytes(QStringLiteral("667788113435026E"))));
    QVERIFY(!Moderation::isOurs(hexBytes(QStringLiteral("6677881134350271"))));
    QVERIFY(!Moderation::isOurs(hexBytes(QStringLiteral("667788113435016F"))));
    QVERIFY(!Moderation::isOurs(hexBytes(QStringLiteral("667788113436026F"))));
    QVERIFY(!Moderation::isOurs(hexBytes(QStringLiteral("66778811343502"))));
    QVERIFY(!Moderation::isOurs(QByteArray()));
    for (const char* why : {"06", "07", "08"}) {
        const QString packet = QStringLiteral("A24B5101") + QLatin1String(why);
        QVERIFY2(Moderation::isFounderPacket(hexBytes(packet)), why);
    }
    QVERIFY(!Moderation::isFounderPacket(hexBytes(QStringLiteral("A24B510103"))));
    QVERIFY(!Moderation::isFounderPacket(hexBytes(QStringLiteral("A24B510109"))));
    QVERIFY(!Moderation::isFounderPacket(hexBytes(QStringLiteral("A24B510206"))));
    QVERIFY(!Moderation::isFounderPacket(hexBytes(QStringLiteral("A34B510106"))));
    QVERIFY(!Moderation::isFounderPacket(hexBytes(QStringLiteral("A24B5101"))));
    QVERIFY(!Moderation::isFounderPacket(QByteArray()));
}

void TestAirGroupModeration::anEntryGivesItsFieldsBackAndComparesAsItsBytes()
{
    const QByteArray key = QByteArray(Moderation::keySize, '\x33');
    const Moderation::Entry text = Moderation::Entry::deletionOfText(key, 1766361600, 0x01020304);
    QCOMPARE(text.bytes().size(), Moderation::entrySize);
    QCOMPARE(text.kind(), Moderation::kindDeletion);
    QCOMPARE(text.key(), key);
    QCOMPARE(text.keyHex(), QStringLiteral("33").repeated(Moderation::keySize));
    QCOMPARE(text.at(), static_cast<quint64>(1766361600));
    QCOMPARE(text.anchorKind(), Moderation::anchorText);
    QCOMPARE(text.anchor(), Moderation::textAnchor(0x01020304));
    QCOMPARE(text.anchorHex(), QStringLiteral("01020304") + QStringLiteral("00").repeated(28));
    QCOMPARE(text.textId(), static_cast<quint32>(0x01020304));
    QVERIFY(!text.isRegister());
    QVERIFY(!text.isNull());
    const QByteArray fileId = QByteArray(Moderation::keySize, '\xF1');
    const Moderation::Entry file = Moderation::Entry::deletionOfFile(key, 1766361600, fileId);
    QCOMPARE(file.anchorKind(), Moderation::anchorFile);
    QCOMPARE(file.anchor(), fileId);
    QCOMPARE(file.textId(), static_cast<quint32>(0));
    const Moderation::Entry ban = Moderation::Entry::ban(key, 0xFFFFFFFFFFFFFFFFULL);
    QCOMPARE(ban.at(), std::numeric_limits<quint64>::max());
    QCOMPARE(ban.kind(), Moderation::kindBan);
    QCOMPARE(ban.anchorKind(), Moderation::anchorNone);
    QCOMPARE(ban.anchor(), QByteArray(Moderation::keySize, '\0'));
    QVERIFY(ban.isRegister());
    QVERIFY(Moderation::Entry::unban(key, 1).isRegister());
    QVERIFY(!Moderation::Entry::purge(key, 1).isRegister());
    QCOMPARE(Moderation::Entry::purge(key, 1).kind(), Moderation::kindPurge);
    QCOMPARE(Moderation::Entry::fromBytes(ban.bytes()), ban);
    QVERIFY(Moderation::Entry::fromBytes(ban.bytes().left(73)).isNull());
    QVERIFY(Moderation::Entry().isNull());
    QCOMPARE(Moderation::Entry().hex(), QString());
    QCOMPARE(Moderation::Entry().kind(), static_cast<quint8>(0));
    QCOMPARE(Moderation::Entry().at(), static_cast<quint64>(0));
    // Unsigned bytes: a ban (01) before a deletion (04), and a key of 80 after one of 7F.
    QVERIFY(ban < text);
    QVERIFY(!(text < ban));
    QVERIFY(Moderation::Entry::ban(QByteArray(Moderation::keySize, '\x7F'), 1)
            < Moderation::Entry::ban(QByteArray(Moderation::keySize, '\x80'), 1));
    QVERIFY(Moderation::compareBytes(QByteArray("\x01", 1), QByteArray("\x01\x00", 2)) < 0);
    QVERIFY(Moderation::compareBytes(QByteArray("\x80", 1), QByteArray("\x7F", 1)) > 0);
    QCOMPARE(Moderation::compareBytes(QByteArray("\xFF", 1), QByteArray("\xFF", 1)), 0);
}

QTEST_GUILESS_MAIN(TestAirGroupModeration)
#include "airgroupmoderation_test.moc"
