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

// KHANDAQ (GRP-16, 28.12.2026): the topics of a group against the shared vectors of
// docs/DESIGN-group-topics.md section 12, read where the repository keeps them
// (tools/topics/topic_vectors.json), never from a copy. A row for every case of every family but
// placed: the block of a message, an event and what it sets, the topic of a file's id and what a
// client of today reads of it, the packet 02 71 read and written, what is dropped and why, what is
// taken from whom, the parts merged in either order, the time a writer sets, the digest, the
// limit, what goes to a peer that joins, the asks, the answers and their pace, where a message
// stands, the rows of the list, what a client of today shows, and the push preview of a topic.
// placed needs the rows as a device stored them, which come with the store of the topics, and is
// left to the level that brings it. The push preview a receiver shows and the fields of the wake
// of a forwarded file are none of the desktop's (docs/PUSH_PREVIEWS.md): those cases are skipped
// with the line that says so. Each family has at least the cases the contract had when this test
// was written; a family or a field that the test does not know fails it, so that none is skipped
// unseen.

#include "src/model/air/airalbum.h"
#include "src/model/air/airfileline.h"
#include "src/model/air/airgroupmoderation.h"
#include "src/model/air/airgrouptopics.h"
#include "src/model/air/airmention.h"
#include "src/model/air/airmodel.h"
#include "src/model/air/airpushpreview.h"
#include "src/model/air/airvideomessage.h"

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QStringList>
#include <QtTest/QtTest>

#include <limits>

#ifndef KHANDAQ_GROUP_TOPICS_VECTORS
#error "KHANDAQ_GROUP_TOPICS_VECTORS names the vectors of the contract (cmake/Testing.cmake)"
#endif

namespace Topics = Air::GroupTopics;
namespace Moderation = Air::GroupModeration;
namespace Preview = Air::PushPreview;

namespace {
// The families run here, each with the fewest cases it may have: as the file had them when this
// test was written, 242 in all. A family may have more.
const char* const familyCases =
    "blocks 17 events 47 fileIds 16 packets 7 reads 23 take 26 merge 10 writeAt 7 digest 4 "
    "limits 7 join 8 ask 7 answer 4 rate 7 where 21 rows 9 oldView 11 push 11";
/** Where the rows of a log stand as a device stored them: run by the level of the store. */
constexpr char placedFamily[] = "placed";
constexpr int placedCases = 21;

/** The time of the push cases, as the reference writes them. */
constexpr qint64 pushTs = 1763571600;

/**
 * The fields of the constants. The test knows six that it does not check: now and seed, those of
 * the file; keys and topics, the names of the keys and the ids that the cases use; fillOpener and
 * eventAuthor, the keys that the cases of a fill and of an event read as theirs.
 */
const char* const constantFields =
    "now seed blockPrefix blockBytes eventPrefix ops titleMaxBytes iconMaxBytes iconAscii "
    "atMaxDigits clockSlackSeconds limitTopics magic version packet kinds kinds.state kinds.ask "
    "kinds.topic stateSize topicFixedSize offsetIconLength flagLast digestLabel emptyDigest "
    "joinDelaySeconds joinJitterSeconds askWaitSeconds asksPerJoin answerPeerSeconds "
    "answersPerMinute tags tags.topic tags.album tags.forward tags.circle topicBits "
    "topicBits.album topicBits.forward topicBits.circle previewMaxBytes previewTitleChars "
    "previewDroppedWhole previewCut wireLanguages sentences sentences.* unnamed unnamed.* keys "
    "keys.* fillOpener eventAuthor gid topics topics.*";

const char* const blockFields =
    "id text write write.topic write.words expect expect.topic expect.rest expect.reason";
const char* const eventFields =
    "id text write write.topic write.op write.at write.icon write.titleHex write.language "
    "write.heldTitleHex expect expect.event expect.event.topic expect.event.op expect.event.at "
    "expect.event.icon expect.event.titleHex expect.event.title expect.reason expect.sets";
const char* const fileIdFields =
    "id chat hex expect expect.topic expect.today expect.today.kind expect.today.album "
    "expect.today.index expect.today.count expect.today.videos expect.today.caption "
    "expect.today.forwarded expect.today.forward expect.today.lengthMs expect.today.side";
const char* const packetFields =
    "id hex length expect expect.kind expect.count expect.digest expect.last expect.id "
    "expect.topic expect.topic.opened expect.topic.named expect.topic.state";
const char* const readFields = "id hex expect expect.read expect.reason";
const char* const takeFields =
    "id what text hex confirmed private edit way role now expect expect.outcome expect.reason";
const char* const mergeFields =
    "id orders expect expect.outcomes expect.held expect.topic expect.topic.opened "
    "expect.topic.named expect.topic.state";
const char* const writeAtFields = "id op now namedAt stateAt expect";
const char* const digestFields = "id records expect expect.count expect.digest expect.preimage";
const char* const limitFields =
    "id fill fill.count fill.openedFrom held offers expect expect.steps expect.steps[].outcome "
    "expect.steps[].gone expect.count expect.digest";
const char* const joinFields = "id event ourRole held peerRole expect";
const char* const askFields = "id ours states after after.* expect";
const char* const answerFields =
    "id held fill fill.count fill.openedFrom expect expect.packets expect.lastFlags";
const char* const rateFields = "id ourRole asks expect";
const char* const whereFields =
    "id held message message.kind message.text message.fileId message.private "
    "message.targetStandsIn message.quoted message.quoted.here message.quoted.standsIn expect "
    "expect.standsIn expect.held";
const char* const rowFields =
    "id held held[].id held[].openedAt fill fill.count fill.openedFrom messages expect "
    "expect.count expect.last";
const char* const oldViewFields =
    "id text expect expect.reply expect.unknownFormat expect.words expect.mentions";
const char* const pushFields =
    "id message message.k message.words message.n message.g message.h message.standsIn "
    "message.titleHeld message.fn message.fc fields fields.tid fields.tt heldHere expect "
    "expect.fields expect.fields.* expect.bytes expect.done expect.left expect.left.* "
    "expect.leftBytes expect.topicTitle";

QJsonObject readVectors()
{
    QFile file(QStringLiteral(KHANDAQ_GROUP_TOPICS_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

/** The vectors, read once for the rows of every test. */
const QJsonObject& vectors()
{
    static const QJsonObject all = readVectors();
    return all;
}

QJsonValue at(const QJsonObject& object, const char* key)
{
    return object.value(QString::fromLatin1(key));
}

QJsonObject constants()
{
    return at(vectors(), "constants").toObject();
}

QString stringOf(const QJsonObject& object, const char* key)
{
    return at(object, key).toString();
}

QJsonObject objectOf(const QJsonObject& object, const char* key)
{
    return at(object, key).toObject();
}

QJsonArray arrayOf(const QJsonObject& object, const char* key)
{
    return at(object, key).toArray();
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
 * A u64 of the vectors, 0 for one left out or null. JSON hands numbers over as doubles, exact up
 * to 2^53: the times of the cases are, and the one past it is the greatest u64, which the double
 * rounds up to 2^64.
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

/** Bytes as the vectors write them: hexadecimal in capitals. */
QString hexOf(const QByteArray& bytes)
{
    return QString::fromLatin1(bytes.toHex().toUpper());
}

/** An id as a text writes it: hexadecimal in small letters. */
QString lowerHexOf(const QByteArray& bytes)
{
    return QString::fromLatin1(bytes.toHex());
}

QByteArray bytesOf(const quint8* bytes, int size)
{
    return QByteArray(reinterpret_cast<const char*>(bytes), size);
}

/** The words of a title of the vectors, given as its UTF-8 in hexadecimal; null for null. */
QString textOfHex(const QJsonValue& value)
{
    return value.isNull() ? QString() : QString::fromUtf8(hexBytes(value.toString()));
}

QStringList stringsOf(const QJsonValue& value)
{
    QStringList out;
    for (const QJsonValue one : value.toArray()) {
        out.append(one.toString());
    }
    return out;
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

QString unknownField(const QJsonValue& value, const QString& path, const QStringList& known);

/**
 * The first field of an object that the test does not know, by its path: expect.steps[].gone is
 * the field gone of an object in the array steps of the object expect. "after.*" knows every
 * field below after, whose names are peers, not fields. Empty when the test knows every field.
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
QString unknownIn(const QJsonObject& c, const char* known)
{
    const QString field = unknownField(c, QString(), fieldNames(known));
    if (field.isEmpty()) {
        return QString();
    }
    return failure(caseName(c), QStringLiteral("unknown field ") + field);
}

/** What a family prints that has fewer cases than the contract had when this test was written. */
QString fewer(const QString& name, int cases, int fewest)
{
    return name + QStringLiteral(": ") + QString::number(cases) + QStringLiteral(" cases, ")
           + QString::number(fewest) + QStringLiteral(" at the least");
}

/** The cases of a family as the rows of a test, by their ids. */
void rowsOf(const char* name)
{
    QTest::addColumn<QJsonObject>("item");
    for (const QJsonValue value : at(vectors(), name).toArray()) {
        const QJsonObject item = value.toObject();
        QTest::newRow(qPrintable(caseName(item))) << item;
    }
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

/** A kind of message of the vectors (12.8); false for one the test does not know. */
bool messageKindOf(const QString& name, Topics::MessageKind* kind)
{
    if (isName(name, "text")) {
        *kind = Topics::MessageKind::Text;
    } else if (isName(name, "file")) {
        *kind = Topics::MessageKind::File;
    } else if (isName(name, "caption")) {
        *kind = Topics::MessageKind::Caption;
    } else if (isName(name, "forwardLine")) {
        *kind = Topics::MessageKind::ForwardLine;
    } else if (isName(name, "edit")) {
        *kind = Topics::MessageKind::Edit;
    } else if (isName(name, "reaction")) {
        *kind = Topics::MessageKind::Reaction;
    } else if (isName(name, "deletion")) {
        *kind = Topics::MessageKind::Deletion;
    } else {
        return false;
    }
    return true;
}

/** A kind of file id as a client of today reads it, as the vectors name it. */
QString kindName(Air::FileLine::Tag::Kind kind)
{
    switch (kind) {
    case Air::FileLine::Tag::Kind::None:
        return QStringLiteral("ordinary");
    case Air::FileLine::Tag::Kind::Forward:
        return QStringLiteral("forward");
    case Air::FileLine::Tag::Kind::Album:
        return QStringLiteral("album");
    case Air::FileLine::Tag::Kind::Circle:
        return QStringLiteral("circle");
    }
    return QString();
}

/**
 * The kind that the desktop's readers of today give an id of 32 bytes: a tag of the vectors, the
 * fields after it, then zeros.
 */
QString kindOfTagged(const QString& tagHex, const QString& fieldsHex)
{
    QByteArray id = hexBytes(tagHex + fieldsHex);
    id.append(QByteArray(Air::FileLine::tagBytes - id.size(), '\0'));
    return kindName(Air::FileLine::readTag(id).kind);
}

/** A pair of numbers of the vectors, as "4 16". */
QString pairText(const QJsonValue& value)
{
    const QJsonArray pair = value.toArray();
    return QString::number(int64Of(pair.at(0))) + QLatin1Char(' ')
           + QString::number(int64Of(pair.at(1)));
}

QString pairText(int first, int second)
{
    return QString::number(first) + QLatin1Char(' ') + QString::number(second);
}

/** JSON as one line, its keys in order, to compare as text and print when it differs. */
QString jsonText(const QJsonObject& object)
{
    return QString::fromUtf8(QJsonDocument(object).toJson(QJsonDocument::Compact));
}

QJsonValue timeOf(quint64 at)
{
    return QJsonValue(static_cast<double>(at));
}

/** A topic's parts as the vectors write them: a part unknown is null. */
QJsonObject topicFieldsOf(const Topics::Topic& topic)
{
    QJsonValue opened;
    if (topic.opened()) {
        opened = QJsonArray{timeOf(topic.openedAt), hexOf(topic.opener)};
    }
    QJsonValue named;
    if (topic.named()) {
        const QString icon = QString::fromUtf8(topic.icon);
        named = QJsonArray{timeOf(topic.namedAt), icon, hexOf(topic.title)};
    }
    QJsonValue state;
    if (topic.stated()) {
        const QString how = topic.closed ? QStringLiteral("closed") : QStringLiteral("open");
        state = QJsonArray{timeOf(topic.stateAt), how};
    }
    QJsonObject out;
    out.insert(QStringLiteral("opened"), opened);
    out.insert(QStringLiteral("named"), named);
    out.insert(QStringLiteral("state"), state);
    return out;
}

/** The key that wrote the events of the vectors. */
QByteArray eventAuthor()
{
    return hexBytes(stringOf(constants(), "eventAuthor"));
}

/**
 * The topics of a fill, as the reference fills them: T1 to Tcount, the id of each its index in 2
 * bytes four times, all three parts at openedFrom + its index, opened by fillOpener, named
 * "T<index>" with no icon, open.
 */
Topics::Held filled(const QJsonObject& fill)
{
    Topics::Held held;
    const QByteArray opener = hexBytes(stringOf(constants(), "fillOpener"));
    const qint64 count = int64Of(fill, "count");
    const quint64 from = u64Of(at(fill, "openedFrom"));
    for (int index = 1; index <= count; ++index) {
        QByteArray id;
        for (int i = 0; i < 4; ++i) {
            id.append(static_cast<char>((index >> 8) & 0xFF));
            id.append(static_cast<char>(index & 0xFF));
        }
        const quint64 when = from + static_cast<quint64>(index);
        const QByteArray title = QByteArrayLiteral("T") + QByteArray::number(index);
        const Topics::Topic topic =
            Topics::topicOf(when, opener, when, QByteArray(), title, when, false);
        held.insert(lowerHexOf(id), topic);
    }
    return held;
}

/** Each record of records offered to held in its order: what does not read, or empty. */
QString offerAll(Topics::Held* held, const QJsonArray& records)
{
    for (const QJsonValue one : records) {
        const Topics::RecordRead read = Topics::readRecord(hexBytes(one.toString()), 0);
        if (!read.reads()) {
            return QStringLiteral("a record does not read: ") + Topics::reasonName(read.reason);
        }
        Topics::offer(held, read.id, read.topic);
    }
    return QString();
}

/** The fields of a preview as a JSON object. */
QJsonObject fieldsOf(const QByteArray& json)
{
    return QJsonDocument::fromJson(json).object();
}

/**
 * What a sender did to fit a preview in 900 bytes, as the vectors say it: each of tt, fc and ac
 * that went, then each of b and g that is shorter, with the code points it kept.
 */
QStringList doneOf(const QJsonObject& before, const QJsonObject& after)
{
    QStringList done;
    for (const char* name : {"tt", "fc", "ac"}) {
        const QString key = QString::fromLatin1(name);
        if (before.contains(key) && !after.contains(key)) {
            done.append(key + QStringLiteral(" dropped"));
        }
    }
    for (const char* name : {"b", "g"}) {
        const QString key = QString::fromLatin1(name);
        const QString kept = after.value(key).toString();
        if (before.contains(key) && before.value(key).toString() != kept) {
            done.append(key + QStringLiteral(" cut to ") + QString::number(kept.toUcs4().size()));
        }
    }
    return done;
}

/** The preview a sender of the vectors writes for a message of its group, before its topic. */
Preview::Payload payloadOf(const QJsonObject& message)
{
    const QString h = stringOf(message, "h");
    const QString gid = stringOf(constants(), "gid");
    const QString group = stringOf(message, "g");
    const QString sender = stringOf(message, "n");
    if (isName(stringOf(message, "k"), "text")) {
        // "gt:", the id of the message in 8 hexadecimal digits, ":", the sender's key there.
        const quint32 messageId = h.mid(3, 8).toUInt(nullptr, 16);
        return Preview::Payload::groupText(stringOf(message, "words"), messageId, h.mid(12), group,
                                           gid, sender, pushTs);
    }
    // "gf:" and the hash of the file.
    return Preview::Payload::groupFile(QStringLiteral("photo.jpg"), h.mid(3), group, gid, sender,
                                       pushTs);
}

/** A text of a group by a sender, for the checks of tid that the vectors do not make. */
Preview::Payload groupHello()
{
    const QString key(64, QLatin1Char('A'));
    const QString gid(64, QLatin1Char('B'));
    return Preview::Payload::groupText(QStringLiteral("Hello"), 1, key, QStringLiteral("Group"),
                                       gid, QStringLiteral("Sender"), pushTs);
}
} // namespace

class TestAirGroupTopics : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void theConstantsAreTheContracts();
    void everyFamilyIsRunHereOrLeftToItsLevel();
    void eachBlockReadsAndWritesAsTheVectorsSay_data();
    void eachBlockReadsAndWritesAsTheVectorsSay();
    void eachEventReadsWritesAndSetsAsTheVectorsSay_data();
    void eachEventReadsWritesAndSetsAsTheVectorsSay();
    void eachFileIdNamesItsTopicAndReadsAsToday_data();
    void eachFileIdNamesItsTopicAndReadsAsToday();
    void eachPacketReadsAndWritesAsTheVectorsSay_data();
    void eachPacketReadsAndWritesAsTheVectorsSay();
    void eachPacketThatDoesNotReadIsDroppedForItsReason_data();
    void eachPacketThatDoesNotReadIsDroppedForItsReason();
    void eachEventAndPacketIsTakenAsTheVectorsSay_data();
    void eachEventAndPacketIsTakenAsTheVectorsSay();
    void thePartsMergeAlikeInEitherOrder_data();
    void thePartsMergeAlikeInEitherOrder();
    void eachWriterSetsTheTimeOfTheVectors_data();
    void eachWriterSetsTheTimeOfTheVectors();
    void theDigestIsTheVectorsInAnyOrder_data();
    void theDigestIsTheVectorsInAnyOrder();
    void aHundredTopicsAreHeldAtMost_data();
    void aHundredTopicsAreHeldAtMost();
    void aManagerSendsAPeerThatJoinsWhatTheVectorsSay_data();
    void aManagerSendsAPeerThatJoinsWhatTheVectorsSay();
    void aJoinerAsksWhomTheVectorsSayOneAtATime_data();
    void aJoinerAsksWhomTheVectorsSayOneAtATime();
    void aManagerAnswersWithEveryTopicItHolds_data();
    void aManagerAnswersWithEveryTopicItHolds();
    void theAsksAreAnsweredAtTheirPace_data();
    void theAsksAreAnsweredAtTheirPace();
    void eachMessageStandsWhereTheVectorsSay_data();
    void eachMessageStandsWhereTheVectorsSay();
    void theRowsOfTheListAreTheVectors_data();
    void theRowsOfTheListAreTheVectors();
    void aClientOfTodayShowsWhatTheVectorsSay_data();
    void aClientOfTodayShowsWhatTheVectorsSay();
    void aPreviewNamesItsTopicAsTheVectorsSay_data();
    void aPreviewNamesItsTopicAsTheVectorsSay();
    void aBlockIsReadByItsCodePoints();
    void anEventNeverReadsBehindABlockAndItsUtf8IsStrict();
    void theFounderOfCommunitySendsNoTopicsItsModeratorsDo();
    void aPeerThatJoinsHearsFiveToElevenSecondsLater();
    void aManagerAnswersOnlyWhenItHoldsTopics();
    void onlyATopicIdIsWrittenAsTid();
};

void TestAirGroupTopics::initTestCase()
{
    const QJsonObject all = vectors();
    QVERIFY2(!all.isEmpty(),
             "tools/topics/topic_vectors.json was not read: " KHANDAQ_GROUP_TOPICS_VECTORS);
    QCOMPARE(stringOf(all, "rule"), QStringLiteral("docs/DESIGN-group-topics.md"));
}

void TestAirGroupTopics::theConstantsAreTheContracts()
{
    const QJsonObject c = constants();
    const QString unknown = unknownField(c, QString(), fieldNames(constantFields));
    QVERIFY2(unknown.isEmpty(), qPrintable(QStringLiteral("constants: unknown field ") + unknown));

    // What the header says, as the contract says it.
    QCOMPARE(stringOf(c, "blockPrefix"), QString::fromLatin1(Topics::blockPrefix));
    QCOMPARE(stringOf(c, "eventPrefix"), QString::fromLatin1(Topics::eventPrefix));
    const QStringList ops = stringsOf(at(c, "ops"));
    QCOMPARE(ops.size(), 4);
    QCOMPARE(ops.at(0), Topics::opName(Topics::Op::New));
    QCOMPARE(ops.at(1), Topics::opName(Topics::Op::Edit));
    QCOMPARE(ops.at(2), Topics::opName(Topics::Op::Close));
    QCOMPARE(ops.at(3), Topics::opName(Topics::Op::Open));
    QCOMPARE(int64Of(c, "titleMaxBytes"), static_cast<qint64>(Topics::titleMaxBytes));
    QCOMPARE(int64Of(c, "iconMaxBytes"), static_cast<qint64>(Topics::iconMaxBytes));
    QCOMPARE(stringOf(c, "iconAscii"), QString::fromLatin1(Topics::iconAscii));
    QCOMPARE(int64Of(c, "atMaxDigits"), static_cast<qint64>(Topics::atMaxDigits));
    QCOMPARE(u64Of(at(c, "clockSlackSeconds")), Topics::clockSlackSeconds);
    QCOMPARE(int64Of(c, "limitTopics"), static_cast<qint64>(Topics::limitTopics));
    QCOMPARE(stringOf(c, "magic"), hexOf(bytesOf(Moderation::magic, Moderation::magicSize)));
    QCOMPARE(int64Of(c, "version"), static_cast<qint64>(Topics::version));
    QCOMPARE(int64Of(c, "packet"), static_cast<qint64>(Topics::pktTopics));
    const QJsonObject kinds = objectOf(c, "kinds");
    QCOMPARE(int64Of(kinds, "state"), static_cast<qint64>(Topics::kindState));
    QCOMPARE(int64Of(kinds, "ask"), static_cast<qint64>(Topics::kindAsk));
    QCOMPARE(int64Of(kinds, "topic"), static_cast<qint64>(Topics::kindTopic));
    QCOMPARE(int64Of(c, "stateSize"), static_cast<qint64>(Topics::stateSize));
    QCOMPARE(int64Of(c, "topicFixedSize"), static_cast<qint64>(Topics::topicFixedSize));
    QCOMPARE(int64Of(c, "offsetIconLength"), static_cast<qint64>(Topics::offsetIconLength));
    QCOMPARE(int64Of(c, "flagLast"), static_cast<qint64>(Topics::flagLast));
    QCOMPARE(stringOf(c, "digestLabel"),
             QString::fromLatin1(Topics::digestLabel, Topics::digestLabelSize));
    QCOMPARE(int64Of(c, "joinDelaySeconds"), Topics::joinDelaySeconds);
    QCOMPARE(int64Of(c, "joinJitterSeconds"), Topics::joinJitterSeconds);
    QCOMPARE(int64Of(c, "askWaitSeconds"), Topics::askWaitSeconds);
    QCOMPARE(int64Of(c, "asksPerJoin"), static_cast<qint64>(Topics::asksPerJoin));
    QCOMPARE(int64Of(c, "answerPeerSeconds"), Topics::answerPeerSeconds);
    QCOMPARE(int64Of(c, "answersPerMinute"), static_cast<qint64>(Topics::answersPerMinute));

    // The tags of files: the topic's, and those of today as the desktop's readers of today take
    // them: an album of two, the forward of a file, a circle of a second.
    const QJsonObject tags = objectOf(c, "tags");
    QCOMPARE(stringOf(tags, "topic"), hexOf(bytesOf(Topics::topicTag, Topics::topicTagSize)));
    const QString ones = QStringLiteral("0101010101010101");
    QCOMPARE(kindOfTagged(stringOf(tags, "album"), ones + QStringLiteral("00020000")),
             QStringLiteral("album"));
    QCOMPARE(kindOfTagged(stringOf(tags, "forward"), ones + QStringLiteral("0000")),
             QStringLiteral("forward"));
    QCOMPARE(kindOfTagged(stringOf(tags, "circle"), QStringLiteral("000003E80001")),
             QStringLiteral("circle"));
    const QJsonObject bits = objectOf(c, "topicBits");
    QCOMPARE(pairText(at(bits, "album")), pairText(Topics::albumTopicBit, Topics::albumTopicAt));
    QCOMPARE(pairText(at(bits, "forward")), pairText(Topics::forwardTopicBit, Topics::forwardTopicAt));
    QCOMPARE(pairText(at(bits, "circle")), pairText(Topics::circleTopicBit, Topics::circleTopicAt));

    // The push preview: its limit, the characters of a title, what goes whole and what is cut, in
    // their order. The desktop writes tt and none of fc and ac (docs/PUSH_PREVIEWS.md).
    QCOMPARE(int64Of(c, "previewMaxBytes"), static_cast<qint64>(Preview::maxPlaintextBytes));
    QCOMPARE(int64Of(c, "previewTitleChars"), static_cast<qint64>(Preview::nameCharacters));
    QCOMPARE(stringsOf(at(c, "previewDroppedWhole")).join(QLatin1Char(' ')),
             QStringLiteral("tt fc ac"));
    QCOMPARE(stringsOf(at(c, "previewCut")).join(QLatin1Char(' ')), QStringLiteral("b g"));
    QStringList languages;
    for (const char* language : Topics::wireLanguages) {
        languages.append(QString::fromLatin1(language));
    }
    QCOMPARE(stringsOf(at(c, "wireLanguages")), languages);

    // What the rules make of them: a block's bytes, the digest of no topic, and the sentences of
    // the events in each language, of a title and of none.
    const QString lessons = stringOf(objectOf(c, "topics"), "Lessons");
    QCOMPARE(int64Of(c, "blockBytes"),
             static_cast<qint64>(Topics::writeBlock(lessons, QString()).toUtf8().size()));
    QCOMPARE(stringOf(c, "emptyDigest"), hexOf(Topics::digest(Topics::Held())));
    const QJsonObject sentences = objectOf(c, "sentences");
    const QJsonObject unnamed = objectOf(c, "unnamed");
    QStringList sorted = languages;
    sorted.sort();
    QCOMPARE(sentences.keys(), sorted);
    QCOMPARE(unnamed.keys(), sorted);
    for (const QString& language : languages) {
        const QJsonObject lines = sentences.value(language).toObject();
        QCOMPARE(lines.size(), ops.size());
        for (const QString& name : ops) {
            Topics::Op op = Topics::Op::New;
            QVERIFY(Topics::readOp(name, &op));
            const QString line = lines.value(name).toString();
            QCOMPARE(Topics::sentence(op, QStringLiteral("%1"), language), line);
            const QString ofNone =
                QString(line).replace(QStringLiteral("%1"), unnamed.value(language).toString());
            QCOMPARE(Topics::sentence(op, QString(), language), ofNone);
        }
    }
}

void TestAirGroupTopics::everyFamilyIsRunHereOrLeftToItsLevel()
{
    const QJsonObject all = vectors();
    const QString placed = QString::fromLatin1(placedFamily);
    QStringList known{QStringLiteral("rule"), QStringLiteral("constants"), placed};
    const QStringList pairs = fieldNames(familyCases);
    QCOMPARE(pairs.size() % 2, 0);
    for (int i = 0; i < pairs.size(); i += 2) {
        const QString& name = pairs.at(i);
        const int fewest = pairs.at(i + 1).toInt();
        known.append(name);
        const int cases = all.value(name).toArray().size();
        QVERIFY2(cases >= fewest, qPrintable(fewer(name, cases, fewest)));
    }
    const int placedHas = all.value(placed).toArray().size();
    QVERIFY2(placedHas >= placedCases, qPrintable(fewer(placed, placedHas, placedCases)));
    // A family that is neither run here nor left to its level fails here, so that none is skipped
    // unseen.
    const QStringList keys = all.keys();
    for (const QString& key : keys) {
        QVERIFY2(known.contains(key), qPrintable(QStringLiteral("unknown family ") + key));
    }
}

void TestAirGroupTopics::eachBlockReadsAndWritesAsTheVectorsSay_data()
{
    rowsOf("blocks");
}

void TestAirGroupTopics::eachBlockReadsAndWritesAsTheVectorsSay()
{
    QFETCH(QJsonObject, item);
    const QString unknown = unknownIn(item, blockFields);
    QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
    const QString text = stringOf(item, "text");
    const QJsonObject expect = objectOf(item, "expect");
    const Topics::BlockRead read = Topics::readBlock(text);
    if (at(expect, "topic").isNull()) {
        // A block that does not read leaves the text whole.
        QCOMPARE(Topics::reasonName(read.reason), stringOf(expect, "reason"));
        QVERIFY(read.topic.isEmpty());
        QCOMPARE(read.rest, text);
        QCOMPARE(Topics::withoutBlock(text), text);
    } else {
        QCOMPARE(read.topic, stringOf(expect, "topic"));
        QCOMPARE(Topics::reasonName(read.reason), QString());
        QCOMPARE(read.rest, stringOf(expect, "rest"));
        QCOMPARE(Topics::withoutBlock(text), stringOf(expect, "rest"));
    }
    if (item.contains(QStringLiteral("write"))) {
        const QJsonObject write = objectOf(item, "write");
        QCOMPARE(Topics::writeBlock(stringOf(write, "topic"), stringOf(write, "words")), text);
    }
}

void TestAirGroupTopics::eachEventReadsWritesAndSetsAsTheVectorsSay_data()
{
    rowsOf("events");
}

void TestAirGroupTopics::eachEventReadsWritesAndSetsAsTheVectorsSay()
{
    QFETCH(QJsonObject, item);
    const QString unknown = unknownIn(item, eventFields);
    QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
    const QString text = stringOf(item, "text");
    const QJsonObject expect = objectOf(item, "expect");
    const Topics::EventRead read = Topics::readEvent(text);
    if (at(expect, "event").isNull()) {
        QVERIFY(!read.isEvent());
        QCOMPARE(Topics::reasonName(read.reason), stringOf(expect, "reason"));
    } else {
        const QJsonObject event = objectOf(expect, "event");
        QVERIFY2(read.isEvent(), qPrintable(Topics::reasonName(read.reason)));
        QCOMPARE(read.event.topic, stringOf(event, "topic"));
        QCOMPARE(Topics::opName(read.event.op), stringOf(event, "op"));
        QCOMPARE(read.event.at, u64Of(at(event, "at")));
        QCOMPARE(read.event.icon, stringOf(event, "icon"));
        QCOMPARE(read.event.title.isNull(), at(event, "title").isNull());
        QCOMPARE(read.event.title, stringOf(event, "title"));
        QCOMPARE(hexOf(read.event.title.toUtf8()), stringOf(event, "titleHex"));
        // What it sets when the author of the vectors wrote it.
        const Topics::Topic sets = Topics::ofEvent(read.event, eventAuthor());
        QCOMPARE(hexOf(Topics::record(read.event.topic, sets)), stringOf(expect, "sets"));
    }
    if (item.contains(QStringLiteral("write"))) {
        const QJsonObject write = objectOf(item, "write");
        Topics::Op op = Topics::Op::New;
        QVERIFY(Topics::readOp(stringOf(write, "op"), &op));
        const QString topic = stringOf(write, "topic");
        const quint64 when = u64Of(at(write, "at"));
        const QString icon = stringOf(write, "icon");
        const QString title = textOfHex(at(write, "titleHex"));
        const QString language = stringOf(write, "language");
        const QString heldTitle = textOfHex(at(write, "heldTitleHex"));
        QCOMPARE(Topics::writeEvent(topic, op, when, icon, title, language, heldTitle), text);
    }
}

void TestAirGroupTopics::eachFileIdNamesItsTopicAndReadsAsToday_data()
{
    rowsOf("fileIds");
}

void TestAirGroupTopics::eachFileIdNamesItsTopicAndReadsAsToday()
{
    QFETCH(QJsonObject, item);
    const QString unknown = unknownIn(item, fileIdFields);
    QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
    const QByteArray id = hexBytes(stringOf(item, "hex"));
    QCOMPARE(id.size(), Topics::fileIdBytes);
    const QString chat = stringOf(item, "chat");
    QVERIFY2(isName(chat, "group") || isName(chat, "person"), qPrintable(chat));
    const QJsonObject expect = objectOf(item, "expect");
    QCOMPARE(Topics::fileTopic(id, isName(chat, "group")), stringOf(expect, "topic"));
    QVERIFY(Topics::fileTopic(id, false).isEmpty());

    // What a client of today reads of it, by the desktop's readers of today.
    const QJsonObject today = objectOf(expect, "today");
    const Air::FileLine::Tag tag = Air::FileLine::readTag(id);
    QCOMPARE(kindName(tag.kind), stringOf(today, "kind"));
    const int index = static_cast<int>(int64Of(today, "index"));
    const Air::Album::Where where =
        index == Air::FileLine::lineIndex ? Air::Album::Where::Text : Air::Album::Where::File;
    Air::Album::Tag album;
    const bool inAlbum = Air::Album::readTag(id, where, &album);
    QCOMPARE(inAlbum, tag.kind == Air::FileLine::Tag::Kind::Album);
    if (inAlbum) {
        QCOMPARE(lowerHexOf(album.albumId), stringOf(today, "album"));
        QCOMPARE(album.isCaption() ? Air::FileLine::lineIndex : album.index, index);
        QCOMPARE(static_cast<qint64>(album.count), int64Of(today, "count"));
        QCOMPARE(static_cast<qint64>(album.videos), int64Of(today, "videos"));
        QCOMPARE(album.hasCaption, boolOf(today, "caption"));
        QCOMPARE(tag.forwarded, boolOf(today, "forwarded"));
    }
    if (tag.kind == Air::FileLine::Tag::Kind::Forward) {
        QCOMPARE(lowerHexOf(tag.forwardId), stringOf(today, "forward"));
        QCOMPARE(tag.index, index);
    }
    const Air::VideoMessage::Tag circle = Air::VideoMessage::readTag(id);
    QCOMPARE(circle.circle, tag.kind == Air::FileLine::Tag::Kind::Circle);
    if (circle.circle) {
        QCOMPARE(circle.durationMs, int64Of(today, "lengthMs"));
        QCOMPARE(static_cast<qint64>(circle.side), int64Of(today, "side"));
        QCOMPARE(tag.forwarded, boolOf(today, "forwarded"));
        QCOMPARE(lowerHexOf(tag.forwardId), stringOf(today, "forward"));
    }
}

void TestAirGroupTopics::eachPacketReadsAndWritesAsTheVectorsSay_data()
{
    rowsOf("packets");
}

void TestAirGroupTopics::eachPacketReadsAndWritesAsTheVectorsSay()
{
    QFETCH(QJsonObject, item);
    const QString unknown = unknownIn(item, packetFields);
    QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
    const QByteArray data = hexBytes(stringOf(item, "hex"));
    QCOMPARE(static_cast<qint64>(data.size()), int64Of(item, "length"));
    const QJsonObject expect = objectOf(item, "expect");
    const Topics::PacketRead read = Topics::readPacket(data);
    QVERIFY2(read.reads(), qPrintable(Topics::reasonName(read.reason)));
    QVERIFY(Topics::isOurs(data));
    const QString kind = stringOf(expect, "kind");
    if (isName(kind, "state") || isName(kind, "ask")) {
        const quint8 written = isName(kind, "state") ? Topics::kindState : Topics::kindAsk;
        QCOMPARE(static_cast<int>(read.kind), static_cast<int>(written));
        QCOMPARE(static_cast<qint64>(read.count), int64Of(expect, "count"));
        QCOMPARE(hexOf(read.digest), stringOf(expect, "digest"));
        QCOMPARE(hexOf(Topics::statePacket(written, read.count, read.digest)), hexOf(data));
        return;
    }
    QVERIFY2(isName(kind, "topic"), qPrintable(kind));
    QCOMPARE(static_cast<int>(read.kind), static_cast<int>(Topics::kindTopic));
    QCOMPARE(read.last, boolOf(expect, "last"));
    QCOMPARE(read.id, stringOf(expect, "id"));
    QCOMPARE(jsonText(topicFieldsOf(read.topic)), jsonText(objectOf(expect, "topic")));
    // Written again, its flags are bit 0 alone: the others are 0 when sent and passed over when
    // read.
    const int flagsAt = Topics::headSize + 1;
    QByteArray again = data;
    again[flagsAt] = static_cast<char>(data.at(flagsAt) & Topics::flagLast);
    QCOMPARE(hexOf(Topics::topicPacket(read.last, read.id, read.topic)), hexOf(again));
}

void TestAirGroupTopics::eachPacketThatDoesNotReadIsDroppedForItsReason_data()
{
    rowsOf("reads");
}

void TestAirGroupTopics::eachPacketThatDoesNotReadIsDroppedForItsReason()
{
    QFETCH(QJsonObject, item);
    const QString unknown = unknownIn(item, readFields);
    QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
    const QJsonObject expect = objectOf(item, "expect");
    QVERIFY(at(expect, "read").isNull());
    const Topics::PacketRead read = Topics::readPacket(hexBytes(stringOf(item, "hex")));
    QVERIFY(!read.reads());
    QCOMPARE(Topics::reasonName(read.reason), stringOf(expect, "reason"));
}

void TestAirGroupTopics::eachEventAndPacketIsTakenAsTheVectorsSay_data()
{
    rowsOf("take");
}

void TestAirGroupTopics::eachEventAndPacketIsTakenAsTheVectorsSay()
{
    QFETCH(QJsonObject, item);
    const QString unknown = unknownIn(item, takeFields);
    QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
    const QString what = stringOf(item, "what");
    const Moderation::Role role = roleOf(stringOf(item, "role"));
    const quint64 now = u64Of(at(item, "now"));
    Topics::Taking taking;
    if (isName(what, "event")) {
        const QString way = stringOf(item, "way");
        QVERIFY2(isName(way, "live") || isName(way, "history"), qPrintable(way));
        // confirmed: the row of the history names its author (rule 9).
        const Topics::EventRead read = Topics::readEvent(stringOf(item, "text"));
        taking = Topics::takeEvent(read, boolOf(item, "private"), boolOf(item, "edit"),
                                   isName(way, "history"), boolOf(item, "confirmed"), role, now);
    } else {
        QVERIFY2(isName(what, "packet"), qPrintable(what));
        const Topics::PacketRead read = Topics::readPacket(hexBytes(stringOf(item, "hex")));
        taking = Topics::takePacket(read, role, now);
    }
    const QJsonObject expect = objectOf(item, "expect");
    QCOMPARE(Topics::outcomeName(taking.outcome), stringOf(expect, "outcome"));
    QCOMPARE(taking.reasonText(), stringOf(expect, "reason"));
    QCOMPARE(taking.taken(), isName(stringOf(expect, "outcome"), "taken"));
}

void TestAirGroupTopics::thePartsMergeAlikeInEitherOrder_data()
{
    rowsOf("merge");
}

void TestAirGroupTopics::thePartsMergeAlikeInEitherOrder()
{
    QFETCH(QJsonObject, item);
    const QString unknown = unknownIn(item, mergeFields);
    QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
    const QJsonObject expect = objectOf(item, "expect");
    const QJsonArray orders = arrayOf(item, "orders");
    const QJsonArray outcomes = arrayOf(expect, "outcomes");
    QVERIFY(!orders.isEmpty());
    QCOMPARE(outcomes.size(), orders.size());
    for (int order = 0; order < orders.size(); ++order) {
        Topics::Held held;
        QString id;
        QStringList got;
        for (const QJsonValue one : orders.at(order).toArray()) {
            const Topics::RecordRead read = Topics::readRecord(hexBytes(one.toString()), 0);
            QVERIFY2(read.reads(), qPrintable(Topics::reasonName(read.reason)));
            id = read.id;
            got.append(Topics::outcomeName(Topics::offer(&held, read.id, read.topic).outcome));
        }
        QCOMPARE(got, stringsOf(outcomes.at(order)));
        QCOMPARE(held.size(), 1);
        QCOMPARE(hexOf(Topics::record(id, held.value(id))), stringOf(expect, "held"));
        QCOMPARE(jsonText(topicFieldsOf(held.value(id))), jsonText(objectOf(expect, "topic")));
    }
}

void TestAirGroupTopics::eachWriterSetsTheTimeOfTheVectors_data()
{
    rowsOf("writeAt");
}

void TestAirGroupTopics::eachWriterSetsTheTimeOfTheVectors()
{
    QFETCH(QJsonObject, item);
    const QString unknown = unknownIn(item, writeAtFields);
    QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
    Topics::Op op = Topics::Op::New;
    QVERIFY(Topics::readOp(stringOf(item, "op"), &op));
    // What this device holds: the name and the state at the times of the case, 0 for one left
    // out.
    const quint64 namedAt = u64Of(at(item, "namedAt"));
    const quint64 stateAt = u64Of(at(item, "stateAt"));
    const Topics::Topic held = Topics::topicOf(0, QByteArray(), namedAt, QByteArray(),
                                               QByteArrayLiteral("T"), stateAt, false);
    QCOMPARE(Topics::writeAt(op, held, u64Of(at(item, "now"))), u64Of(at(item, "expect")));
}

void TestAirGroupTopics::theDigestIsTheVectorsInAnyOrder_data()
{
    rowsOf("digest");
}

void TestAirGroupTopics::theDigestIsTheVectorsInAnyOrder()
{
    QFETCH(QJsonObject, item);
    const QString unknown = unknownIn(item, digestFields);
    QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
    Topics::Held held;
    const QString failed = offerAll(&held, arrayOf(item, "records"));
    QVERIFY2(failed.isEmpty(), qPrintable(failed));
    const QJsonObject expect = objectOf(item, "expect");
    QCOMPARE(static_cast<qint64>(held.size()), int64Of(expect, "count"));
    QCOMPARE(hexOf(Topics::digest(held)), stringOf(expect, "digest"));
    QCOMPARE(hexOf(Topics::preimage(held)), stringOf(expect, "preimage"));
}

void TestAirGroupTopics::aHundredTopicsAreHeldAtMost_data()
{
    rowsOf("limits");
}

void TestAirGroupTopics::aHundredTopicsAreHeldAtMost()
{
    QFETCH(QJsonObject, item);
    const QString unknown = unknownIn(item, limitFields);
    QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
    Topics::Held held = filled(objectOf(item, "fill"));
    const QString failed = offerAll(&held, arrayOf(item, "held"));
    QVERIFY2(failed.isEmpty(), qPrintable(failed));
    const QJsonObject expect = objectOf(item, "expect");
    const QJsonArray offers = arrayOf(item, "offers");
    const QJsonArray steps = arrayOf(expect, "steps");
    QCOMPARE(steps.size(), offers.size());
    for (int i = 0; i < offers.size(); ++i) {
        const Topics::RecordRead read = Topics::readRecord(hexBytes(offers.at(i).toString()), 0);
        QVERIFY2(read.reads(), qPrintable(Topics::reasonName(read.reason)));
        const Topics::Offer result = Topics::offer(&held, read.id, read.topic);
        const QJsonObject step = steps.at(i).toObject();
        QCOMPARE(Topics::outcomeName(result.outcome), stringOf(step, "outcome"));
        QCOMPARE(result.gone, stringOf(step, "gone").toLower());
    }
    QCOMPARE(static_cast<qint64>(held.size()), int64Of(expect, "count"));
    QCOMPARE(hexOf(Topics::digest(held)), stringOf(expect, "digest"));
}

void TestAirGroupTopics::aManagerSendsAPeerThatJoinsWhatTheVectorsSay_data()
{
    rowsOf("join");
}

void TestAirGroupTopics::aManagerSendsAPeerThatJoinsWhatTheVectorsSay()
{
    QFETCH(QJsonObject, item);
    const QString unknown = unknownIn(item, joinFields);
    QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
    // An observer made a member may ask from then on, as a peer that joins.
    const QString event = stringOf(item, "event");
    QVERIFY2(isName(event, "join") || isName(event, "madeMember"), qPrintable(event));
    const Moderation::Role ourRole = roleOf(stringOf(item, "ourRole"));
    const Moderation::Role peerRole = roleOf(stringOf(item, "peerRole"));
    const int held = static_cast<int>(int64Of(item, "held"));
    const Topics::AtJoin sent = Topics::atJoin(ourRole, held, peerRole, false);
    QCOMPARE(Topics::atJoinName(sent), stringOf(item, "expect"));
}

void TestAirGroupTopics::aJoinerAsksWhomTheVectorsSayOneAtATime_data()
{
    rowsOf("ask");
}

void TestAirGroupTopics::aJoinerAsksWhomTheVectorsSayOneAtATime()
{
    QFETCH(QJsonObject, item);
    const QString unknown = unknownIn(item, askFields);
    QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
    // The states come at the join; each answer awaited ends with what we hold then (after).
    const QJsonObject after = objectOf(item, "after");
    QString ours = stringOf(item, "ours");
    Topics::Asking asking;
    QStringList asked;
    for (const QJsonValue one : arrayOf(item, "states")) {
        const QJsonArray state = one.toArray();
        QCOMPARE(state.size(), 3);
        const QString whom = asking.state(state.at(0).toString(), roleOf(state.at(1).toString()),
                                          state.at(2).toString(), ours);
        if (!whom.isEmpty()) {
            asked.append(whom);
        }
    }
    while (!asking.asked().isEmpty()) {
        QVERIFY2(asked.size() <= Topics::asksPerJoin, qPrintable(asked.join(QLatin1Char(' '))));
        const QString manager = asking.asked();
        if (after.contains(manager)) {
            ours = after.value(manager).toString();
        }
        const QString whom = asking.settled(ours);
        if (!whom.isEmpty()) {
            asked.append(whom);
        }
    }
    QCOMPARE(asked, stringsOf(at(item, "expect")));
}

void TestAirGroupTopics::aManagerAnswersWithEveryTopicItHolds_data()
{
    rowsOf("answer");
}

void TestAirGroupTopics::aManagerAnswersWithEveryTopicItHolds()
{
    QFETCH(QJsonObject, item);
    const QString unknown = unknownIn(item, answerFields);
    QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
    if (item.contains(QStringLiteral("fill"))) {
        // A hundred topics: a packet each, and the flags of the last ones.
        const QVector<QByteArray> packets = Topics::answerPackets(filled(objectOf(item, "fill")));
        const QJsonObject expect = objectOf(item, "expect");
        QCOMPARE(static_cast<qint64>(packets.size()), int64Of(expect, "packets"));
        const QJsonArray flags = arrayOf(expect, "lastFlags");
        QVERIFY(packets.size() >= flags.size());
        const int flagsAt = Topics::headSize + 1;
        for (int i = 0; i < flags.size(); ++i) {
            const QByteArray& packet = packets.at(packets.size() - flags.size() + i);
            QCOMPARE(static_cast<qint64>(static_cast<quint8>(packet.at(flagsAt))),
                     int64Of(flags.at(i)));
        }
        return;
    }
    Topics::Held held;
    const QString failed = offerAll(&held, arrayOf(item, "held"));
    QVERIFY2(failed.isEmpty(), qPrintable(failed));
    const QVector<QByteArray> answered = Topics::answerPackets(held);
    QStringList packets;
    for (const QByteArray& packet : answered) {
        packets.append(hexOf(packet));
    }
    QCOMPARE(packets, stringsOf(at(item, "expect")));
}

void TestAirGroupTopics::theAsksAreAnsweredAtTheirPace_data()
{
    rowsOf("rate");
}

void TestAirGroupTopics::theAsksAreAnsweredAtTheirPace()
{
    QFETCH(QJsonObject, item);
    const QString unknown = unknownIn(item, rateFields);
    QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
    // Each ask: the peer, its second, and whether its count and digest are ours.
    const Moderation::Role ourRole = roleOf(stringOf(item, "ourRole"));
    Topics::AnswerPace pace;
    QStringList answered;
    for (const QJsonValue one : arrayOf(item, "asks")) {
        const QJsonArray ask = one.toArray();
        QCOMPARE(ask.size(), 3);
        const bool answers = Topics::answersAsk(ourRole, 1, false, ask.at(2).toBool(), &pace,
                                                ask.at(0).toString(), int64Of(ask.at(1)));
        answered.append(answers ? QStringLiteral("true") : QStringLiteral("false"));
    }
    QStringList expected;
    for (const QJsonValue one : arrayOf(item, "expect")) {
        expected.append(one.toBool() ? QStringLiteral("true") : QStringLiteral("false"));
    }
    QCOMPARE(answered, expected);
}

void TestAirGroupTopics::eachMessageStandsWhereTheVectorsSay_data()
{
    rowsOf("where");
}

void TestAirGroupTopics::eachMessageStandsWhereTheVectorsSay()
{
    QFETCH(QJsonObject, item);
    const QString unknown = unknownIn(item, whereFields);
    QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
    const QJsonObject json = objectOf(item, "message");
    Topics::Message message;
    const QString kind = stringOf(json, "kind");
    QVERIFY2(messageKindOf(kind, &message.kind), qPrintable(kind));
    message.isPrivate = boolOf(json, "private");
    message.text = stringOf(json, "text");
    message.fileId = hexBytes(stringOf(json, "fileId"));
    message.targetStandsIn = stringOf(json, "targetStandsIn");
    // A reply whose quoted message is here: where that one stands, General too.
    const QJsonObject quoted = objectOf(json, "quoted");
    if (boolOf(quoted, "here")) {
        message.quotedStandsIn = stringOf(quoted, "standsIn");
    }
    const QString stands = Topics::standsIn(message);
    const QJsonObject expect = objectOf(item, "expect");
    QCOMPARE(stands, stringOf(expect, "standsIn"));
    if (isName(stands, Topics::none) || isName(stands, Topics::general)) {
        QVERIFY(at(expect, "held").isNull());
    } else {
        QVERIFY(at(expect, "held").isBool());
        QCOMPARE(stringsOf(at(item, "held")).contains(stands), boolOf(expect, "held"));
    }
}

void TestAirGroupTopics::theRowsOfTheListAreTheVectors_data()
{
    rowsOf("rows");
}

void TestAirGroupTopics::theRowsOfTheListAreTheVectors()
{
    QFETCH(QJsonObject, item);
    const QString unknown = unknownIn(item, rowFields);
    QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
    QMap<QString, quint64> openedAt;
    if (item.contains(QStringLiteral("fill"))) {
        const Topics::Held held = filled(objectOf(item, "fill"));
        for (auto each = held.constBegin(); each != held.constEnd(); ++each) {
            openedAt.insert(each.key(), each.value().openedAt);
        }
    }
    for (const QJsonValue one : arrayOf(item, "held")) {
        const QJsonObject topic = one.toObject();
        openedAt.insert(stringOf(topic, "id"), u64Of(at(topic, "openedAt")));
    }
    // The latest message here of each topic id but General's.
    QMap<QString, qint64> latestMs;
    for (const QJsonValue one : arrayOf(item, "messages")) {
        const QJsonArray message = one.toArray();
        const QString topic = message.at(0).toString();
        if (!isName(topic, Topics::general)) {
            latestMs.insert(topic, qMax(latestMs.value(topic, 0), int64Of(message.at(1))));
        }
    }
    const QStringList shown = Topics::rows(openedAt, latestMs);
    const QJsonValue expect = at(item, "expect");
    if (expect.isArray()) {
        QCOMPARE(shown, stringsOf(expect));
        return;
    }
    // A long list: how many rows, and the last three.
    QCOMPARE(static_cast<qint64>(shown.size()), int64Of(expect.toObject(), "count"));
    const QStringList last = shown.mid(shown.size() - 3);
    QCOMPARE(last, stringsOf(at(expect.toObject(), "last")));
}

void TestAirGroupTopics::aClientOfTodayShowsWhatTheVectorsSay_data()
{
    rowsOf("oldView");
}

void TestAirGroupTopics::aClientOfTodayShowsWhatTheVectorsSay()
{
    QFETCH(QJsonObject, item);
    const QString unknown = unknownIn(item, oldViewFields);
    QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
    // The desktop of today: its readers of a text and of its mentions, which this level leaves as
    // they are.
    const QString text = stringOf(item, "text");
    const QJsonObject expect = objectOf(item, "expect");
    const Air::MessageText shown = Air::readMessageText(text);
    QCOMPARE(shown.reply, boolOf(expect, "reply"));
    QCOMPARE(shown.unreadable, boolOf(expect, "unknownFormat"));
    QCOMPARE(shown.body, stringOf(expect, "words"));
    QStringList keys;
    for (const Air::Mention& mention : Air::readMentions(text)) {
        keys.append(mention.key);
    }
    QCOMPARE(keys, stringsOf(at(expect, "mentions")));
}

void TestAirGroupTopics::aPreviewNamesItsTopicAsTheVectorsSay_data()
{
    rowsOf("push");
}

void TestAirGroupTopics::aPreviewNamesItsTopicAsTheVectorsSay()
{
    QFETCH(QJsonObject, item);
    const QString unknown = unknownIn(item, pushFields);
    QVERIFY2(unknown.isEmpty(), qPrintable(unknown));
    if (!item.contains(QStringLiteral("message"))) {
        QSKIP("docs/PUSH_PREVIEWS.md: The desktop has no push: it sends none of 190/01, 190/02 "
              "and 190/03 and is never woken.");
    }
    const QJsonObject message = objectOf(item, "message");
    if (message.contains(QStringLiteral("fn"))) {
        QSKIP("docs/PUSH_PREVIEWS.md: The desktop's wake of a forwarded file carries neither "
              "field (phones first, 15.12.2026); its line wakes nobody, as before");
    }
    const QString kind = stringOf(message, "k");
    QVERIFY2(isName(kind, "text") || isName(kind, "photo"), qPrintable(kind));
    Preview::Payload payload = payloadOf(message);
    payload.inTopic(stringOf(message, "standsIn"), stringOf(message, "titleHeld"));
    const QJsonObject expect = objectOf(item, "expect");
    const QByteArray written = payload.serialize();
    QCOMPARE(jsonText(fieldsOf(written)), jsonText(objectOf(expect, "fields")));
    QCOMPARE(static_cast<qint64>(written.size()), int64Of(expect, "bytes"));
    // At most 900 bytes: what is left, its bytes, and what went to make it fit.
    const QByteArray left = payload.toJson();
    QVERIFY2(!left.isEmpty(), "it does not fit");
    QCOMPARE(jsonText(fieldsOf(left)), jsonText(objectOf(expect, "left")));
    QCOMPARE(static_cast<qint64>(left.size()), int64Of(expect, "leftBytes"));
    QCOMPARE(doneOf(fieldsOf(written), fieldsOf(left)), stringsOf(at(expect, "done")));
}

void TestAirGroupTopics::aBlockIsReadByItsCodePoints()
{
    // A block is read as the reference reads it, by code points: 16 characters outside the BMP
    // are 32 UTF-16 units and still the 16 of an id, which are no hexadecimal digits.
    const QString smile = QStringLiteral("\U0001F600");
    const QString prefix = QString::fromLatin1(Topics::blockPrefix);
    const QString digits = QStringLiteral("91afa260d5159ac");
    const QString end = QStringLiteral("]");
    const QString smiles = prefix + smile.repeated(16) + end + QStringLiteral("\nx");
    QCOMPARE(Topics::reasonName(Topics::readBlock(smiles).reason), QStringLiteral("hex"));
    const QString oneSmile = prefix + digits + smile + end;
    QCOMPARE(Topics::reasonName(Topics::readBlock(oneSmile).reason), QStringLiteral("hex"));
    const QString past = prefix + digits + smile + QStringLiteral("d") + end;
    QCOMPARE(Topics::reasonName(Topics::readBlock(past).reason), QStringLiteral("length"));
    QCOMPARE(Topics::reasonName(Topics::readBlock(prefix).reason), QStringLiteral("length"));
    QVERIFY(Topics::isTopicId(QStringLiteral("91afa260d5159acd")));
    QVERIFY(!Topics::isTopicId(QStringLiteral("91AFA260D5159ACD")));
    QVERIFY(!Topics::isTopicId(QStringLiteral("0000000000000000")));
    QVERIFY(!Topics::isTopicId(QString::fromLatin1(Topics::general)));
}

void TestAirGroupTopics::anEventNeverReadsBehindABlockAndItsUtf8IsStrict()
{
    const Topics::EventRead plain = Topics::readEvent(QStringLiteral("Hello"));
    QCOMPARE(Topics::reasonName(plain.reason), QStringLiteral("prefix"));
    QVERIFY(!plain.isEvent());
    const QString event = QStringLiteral("[KQ|tc|91afa260d5159acd|close|1798106400||]\nx");
    const QString blocked = Topics::writeBlock(QStringLiteral("5e36ec6f20716a9c"), event);
    QVERIFY(!blocked.isEmpty());
    const Topics::EventRead behind = Topics::readEvent(blocked);
    QCOMPARE(Topics::reasonName(behind.reason), QStringLiteral("prefix"));
    QVERIFY(!behind.isEvent());
    // UTF-8 as table 3-7 of Unicode has it: U+10FFFF and U+D7FF are; past U+10FFFF, a sequence
    // cut short, an overlong form and a surrogate are not.
    QVERIFY(Topics::validUtf8(hexBytes(QStringLiteral("F48FBFBF"))));
    QVERIFY(Topics::validUtf8(hexBytes(QStringLiteral("ED9FBF"))));
    QVERIFY(!Topics::validUtf8(hexBytes(QStringLiteral("F4908080"))));
    QVERIFY(!Topics::validUtf8(hexBytes(QStringLiteral("E282"))));
    QVERIFY(!Topics::validUtf8(hexBytes(QStringLiteral("C080"))));
    QVERIFY(!Topics::validUtf8(hexBytes(QStringLiteral("EDA080"))));
    // Half of a pair of UTF-16 units is no code point, and no icon.
    QVERIFY(!Topics::iconOk(QString(QChar(0xD83D))));
    QVERIFY(Topics::iconOk(QStringLiteral("\U0001F4DA")));
}

void TestAirGroupTopics::theFounderOfCommunitySendsNoTopicsItsModeratorsDo()
{
    // Rule 41: the founder of Khandaq Community holds no topics and sends none; its moderators,
    // and the founder of any other group, do.
    const Moderation::Role founder = Moderation::Role::Founder;
    const Moderation::Role moderator = Moderation::Role::Moderator;
    const Moderation::Role member = Moderation::Role::Member;
    QCOMPARE(Topics::atJoinName(Topics::atJoin(founder, 3, member, true)),
             QStringLiteral("nothing"));
    QCOMPARE(Topics::atJoinName(Topics::atJoin(moderator, 3, member, true)),
             QStringLiteral("state"));
    QCOMPARE(Topics::atJoinName(Topics::atJoin(founder, 3, member, false)),
             QStringLiteral("state"));
    QVERIFY(!Topics::sends(founder, 3, true));
    QVERIFY(Topics::sends(moderator, 3, true));
    Topics::AnswerPace pace;
    const QString peer = QStringLiteral("peer");
    QVERIFY(!Topics::answersAsk(founder, 3, true, false, &pace, peer, 0));
    QVERIFY(Topics::answersAsk(moderator, 3, true, false, &pace, peer, 0));
}

void TestAirGroupTopics::aPeerThatJoinsHearsFiveToElevenSecondsLater()
{
    QCOMPARE(Topics::joinDelayMs(0), static_cast<qint64>(5000));
    QCOMPARE(Topics::joinDelayMs(6000), static_cast<qint64>(11000));
    QCOMPARE(Topics::joinDelayMs(-1), static_cast<qint64>(5000));
    QCOMPARE(Topics::joinDelayMs(6001), static_cast<qint64>(11000));
}

void TestAirGroupTopics::aManagerAnswersOnlyWhenItHoldsTopics()
{
    const Moderation::Role moderator = Moderation::Role::Moderator;
    Topics::AnswerPace pace;
    QVERIFY(Topics::answersAsk(moderator, 1, false, false, &pace, QStringLiteral("first"), 0));
    QVERIFY(!Topics::answersAsk(moderator, 0, false, false, &pace, QStringLiteral("second"), 1));
}

void TestAirGroupTopics::onlyATopicIdIsWrittenAsTid()
{
    const QString lessons = QStringLiteral("91afa260d5159acd");
    Preview::Payload inLessons = groupHello();
    inLessons.inTopic(lessons, QStringLiteral("Lessons"));
    const QJsonObject fields = fieldsOf(inLessons.serialize());
    QCOMPARE(fields.value(QStringLiteral("tid")).toString(), lessons);
    QCOMPARE(fields.value(QStringLiteral("tt")).toString(), QStringLiteral("Lessons"));
    // No id of a topic: all zero, General, in capitals, none.
    QStringList noTopics;
    noTopics << QStringLiteral("0000000000000000") << QString::fromLatin1(Topics::general)
             << QStringLiteral("91AFA260D5159ACD") << QString();
    for (const QString& id : noTopics) {
        Preview::Payload inNone = groupHello();
        inNone.inTopic(id, QStringLiteral("Lessons"));
        const QJsonObject none = fieldsOf(inNone.serialize());
        QVERIFY2(!none.contains(QStringLiteral("tid")), qPrintable(id));
        QVERIFY2(!none.contains(QStringLiteral("tt")), qPrintable(id));
    }
}

QTEST_GUILESS_MAIN(TestAirGroupTopics)
#include "airgrouptopics_test.moc"
