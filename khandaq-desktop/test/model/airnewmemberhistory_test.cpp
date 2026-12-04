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

// KHANDAQ (inbox #137, 04.12.2026): the history for new members against the shared vectors of
// docs/DESIGN-history-new-members.md, read where the repository keeps them
// (tools/history/new_member_history_vectors.json), never from a copy. Every case of every part:
// the packets byte by byte, what a receiver reads or drops, the setting, the order of the
// candidates, a serve, the verdict, a row against a session and the next request. Each part counts
// the cases it ran against the file and against the contract, so that none is skipped unseen.

#include "src/model/air/airnewmemberhistory.h"
#include "src/model/air/aircommunity.h"

#include <QCryptographicHash>
#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QStringList>
#include <QtTest/QtTest>

#ifndef KHANDAQ_NEW_MEMBER_HISTORY_VECTORS
#error "KHANDAQ_NEW_MEMBER_HISTORY_VECTORS names the vectors of the contract (cmake/Testing.cmake)"
#endif

using namespace Air;

namespace {
// The cases of each part, as the contract counts them (section "Tests and vectors"): 94 in all.
constexpr int packetCases = 14;
constexpr int dropCases = 22;
constexpr int settingCases = 8;
constexpr int candidateCases = 6;
constexpr int selectCases = 8;
constexpr int verdictCases = 17;
constexpr int acceptCases = 7;
constexpr int nextCases = 12;
constexpr int allCases = 94;

const char* const verdictNames[] = {"serving", "hidden", "unknown", "busy", "nothing"};
const char* const formNames[] = {"text", "whole", "voice", "preview"};
const char* const acceptNames[] = {"today", "session", "drop"};

QJsonObject vectors()
{
    QFile file(QStringLiteral(KHANDAQ_NEW_MEMBER_HISTORY_VECTORS));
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

qint64 int64Of(const QJsonObject& object, const char* key)
{
    return static_cast<qint64>(at(object, key).toDouble());
}

int intOf(const QJsonObject& object, const char* key)
{
    return static_cast<int>(int64Of(object, key));
}

QString stringOf(const QJsonObject& object, const char* key)
{
    return at(object, key).toString();
}

bool boolOf(const QJsonObject& object, const char* key)
{
    return at(object, key).toBool();
}

QByteArray hexBytes(const QJsonObject& object, const char* key)
{
    return QByteArray::fromHex(stringOf(object, key).toLatin1());
}

QString upperHex(const QByteArray& bytes)
{
    return QString::fromLatin1(bytes.toHex().toUpper());
}

bool isName(const QString& value, const char* name)
{
    return value == QLatin1String(name);
}

/** A JSON value in one line, keys sorted, to compare what was read with what the case expects. */
QString canonical(const QJsonValue& value)
{
    if (value.isObject()) {
        return QString::fromUtf8(QJsonDocument(value.toObject()).toJson(QJsonDocument::Compact));
    }
    return value.isNull() || value.isUndefined() ? QStringLiteral("null")
                                                 : QStringLiteral("not an object");
}

int settingOf(const QString& name)
{
    if (isName(name, "visible")) {
        return NewMemberHistory::settingVisible;
    }
    return isName(name, "hidden") ? NewMemberHistory::settingHidden
                                  : NewMemberHistory::settingUnknown;
}

QString settingName(int value)
{
    switch (value) {
    case NewMemberHistory::settingVisible:
        return QStringLiteral("visible");
    case NewMemberHistory::settingHidden:
        return QStringLiteral("hidden");
    default:
        return QStringLiteral("unknown");
    }
}

int verdictOf(const QString& name)
{
    for (int i = 0; i <= NewMemberHistory::verdictNothing; ++i) {
        if (isName(name, verdictNames[i])) {
            return i;
        }
    }
    return -1;
}

void fillFileRow(NewMemberHistory::FileRow& row, const QJsonObject& fields)
{
    row.session = static_cast<quint32>(int64Of(fields, "session"));
    row.msgId = hexBytes(fields, "msgId");
    row.author = hexBytes(fields, "author");
    row.ts = int64Of(fields, "ts");
    row.name = stringOf(fields, "name");
    row.filename = stringOf(fields, "filename");
}

/** The packet of a kind from the fields of a case, with this port's builders. */
QByteArray build(const QString& kind, const QJsonObject& fields)
{
    const quint32 session = static_cast<quint32>(int64Of(fields, "session"));
    if (isName(kind, "request")) {
        return NewMemberHistory::request(session, int64Of(fields, "since"),
                                         int64Of(fields, "until"), intOf(fields, "most"),
                                         intOf(fields, "flags"));
    }
    if (isName(kind, "answer")) {
        return NewMemberHistory::answer(session, verdictOf(stringOf(fields, "verdict")),
                                        int64Of(fields, "coverFrom"), intOf(fields, "rows"),
                                        int64Of(fields, "bytes"));
    }
    if (isName(kind, "preview")) {
        NewMemberHistory::Preview row;
        fillFileRow(row, fields);
        row.size = int64Of(fields, "size");
        row.width = intOf(fields, "width");
        row.height = intOf(fields, "height");
        row.jpeg = hexBytes(fields, "jpeg");
        return NewMemberHistory::preview(row);
    }
    if (isName(kind, "voice")) {
        NewMemberHistory::Voice row;
        fillFileRow(row, fields);
        row.size = intOf(fields, "size");
        row.chunks = intOf(fields, "chunks");
        row.sha256 = hexBytes(fields, "sha256");
        return NewMemberHistory::voice(row);
    }
    if (isName(kind, "part")) {
        const QByteArray payload = hexBytes(fields, "payload");
        return NewMemberHistory::part(session, hexBytes(fields, "msgId"), intOf(fields, "index"),
                                      payload, 0, payload.size());
    }
    if (isName(kind, "end")) {
        return NewMemberHistory::end(session,
                                     isName(stringOf(fields, "status"), "complete")
                                         ? NewMemberHistory::statusComplete
                                         : NewMemberHistory::statusStopped,
                                     intOf(fields, "rows"), int64Of(fields, "newest"));
    }
    if (isName(kind, "setting")) {
        return NewMemberHistory::setting(isName(stringOf(fields, "value"), "visible"));
    }
    return QByteArray();
}

QJsonObject fileRowJson(const NewMemberHistory::FileRow& row)
{
    QJsonObject out;
    out.insert(QStringLiteral("session"), static_cast<qint64>(row.session));
    out.insert(QStringLiteral("msgId"), upperHex(row.msgId));
    out.insert(QStringLiteral("author"), upperHex(row.author));
    out.insert(QStringLiteral("ts"), row.ts);
    out.insert(QStringLiteral("name"), row.name);
    out.insert(QStringLiteral("filename"), row.filename);
    return out;
}

/**
 * What this port's reader of that kind makes of the bytes, with the keys the vectors give: null
 * when it drops the packet.
 */
QJsonValue readJson(const QString& kind, const QByteArray& data)
{
    QJsonObject out;
    if (isName(kind, "request")) {
        const NewMemberHistory::Request got = NewMemberHistory::readRequest(data);
        if (!got.ok) {
            return QJsonValue();
        }
        out.insert(QStringLiteral("session"), static_cast<qint64>(got.session));
        out.insert(QStringLiteral("since"), got.since);
        out.insert(QStringLiteral("until"), got.until);
        out.insert(QStringLiteral("most"), got.most);
        out.insert(QStringLiteral("flags"), got.flags);
        return out;
    }
    if (isName(kind, "answer")) {
        const NewMemberHistory::Answer got = NewMemberHistory::readAnswer(data);
        if (!got.ok) {
            return QJsonValue();
        }
        out.insert(QStringLiteral("session"), static_cast<qint64>(got.session));
        out.insert(QStringLiteral("verdict"), QString::fromLatin1(verdictNames[got.verdict]));
        out.insert(QStringLiteral("coverFrom"), got.coverFrom);
        out.insert(QStringLiteral("rows"), got.rows);
        out.insert(QStringLiteral("bytes"), got.bytes);
        return out;
    }
    if (isName(kind, "preview")) {
        const NewMemberHistory::Preview got = NewMemberHistory::readPreview(data);
        if (!got.ok) {
            return QJsonValue();
        }
        out = fileRowJson(got);
        out.insert(QStringLiteral("size"), got.size);
        out.insert(QStringLiteral("width"), got.width);
        out.insert(QStringLiteral("height"), got.height);
        out.insert(QStringLiteral("jpegBytes"), got.jpeg.size());
        return out;
    }
    if (isName(kind, "voice")) {
        const NewMemberHistory::Voice got = NewMemberHistory::readVoice(data);
        if (!got.ok) {
            return QJsonValue();
        }
        out = fileRowJson(got);
        out.insert(QStringLiteral("size"), got.size);
        out.insert(QStringLiteral("chunks"), got.chunks);
        out.insert(QStringLiteral("sha256"), upperHex(got.sha256));
        return out;
    }
    if (isName(kind, "part")) {
        const NewMemberHistory::Part got = NewMemberHistory::readPart(data);
        if (!got.ok) {
            return QJsonValue();
        }
        out.insert(QStringLiteral("session"), static_cast<qint64>(got.session));
        out.insert(QStringLiteral("msgId"), upperHex(got.msgId));
        out.insert(QStringLiteral("index"), got.index);
        out.insert(QStringLiteral("payloadBytes"), got.payload.size());
        return out;
    }
    if (isName(kind, "end")) {
        const NewMemberHistory::End got = NewMemberHistory::readEnd(data);
        if (!got.ok) {
            return QJsonValue();
        }
        out.insert(QStringLiteral("session"), static_cast<qint64>(got.session));
        out.insert(QStringLiteral("status"), got.status == NewMemberHistory::statusComplete
                                                 ? QStringLiteral("complete")
                                                 : QStringLiteral("stopped"));
        out.insert(QStringLiteral("rows"), got.rows);
        out.insert(QStringLiteral("newest"), got.newest);
        return out;
    }
    if (isName(kind, "setting")) {
        const int value = NewMemberHistory::readSetting(data);
        if (value == NewMemberHistory::settingUnknown) {
            return QJsonValue();
        }
        out.insert(QStringLiteral("value"), settingName(value));
        return out;
    }
    const QString unknownKind = QStringLiteral("a kind this test does not know: ") + kind;
    return unknownKind;
}

/** A voice note of 100,000 bytes and its head, as a server announces it. */
NewMemberHistory::Voice voiceHead(const QByteArray& whole)
{
    NewMemberHistory::Voice head;
    head.ok = true;
    head.session = 7;
    head.msgId = QByteArray(32, '\xA1');
    head.author = QByteArray(32, '\x44');
    head.ts = 1764799200;
    head.name = QStringLiteral("Isa");
    head.filename = QStringLiteral("1764800000123.file.m4a");
    head.size = whole.size();
    head.chunks = NewMemberHistory::chunksOf(whole.size());
    head.sha256 = QCryptographicHash::hash(whole, QCryptographicHash::Sha256);
    return head;
}

/** The part of that index of the note, as it comes off the wire. */
NewMemberHistory::Part partOf(const NewMemberHistory::Voice& head, const QByteArray& whole,
                              int index)
{
    const int offset = index * NewMemberHistory::chunkPayload;
    return NewMemberHistory::readPart(NewMemberHistory::part(head.session, head.msgId, index,
                                                             whole, offset,
                                                             NewMemberHistory::chunkPayload));
}

/** Takes the part of that index of the bytes into the note under way. */
int takeIndex(NewMemberHistory::VoiceAssembly& note, const NewMemberHistory::Voice& head,
              const QByteArray& whole, int index)
{
    return NewMemberHistory::takePart(&note, partOf(head, whole, index));
}
} // namespace

class TestAirNewMemberHistory : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void theConstantsAreTheContracts();
    void everyPacketIsBuiltByteByByteAndReadBack();
    void aReceiverDropsWhatTheContractDrops();
    void theSettingIsTakenFromTheFounderAloneAndCommunityIsVisible();
    void theCandidatesAreAskedLowestKeyFirst();
    void aServeSendsTheNewestRowsOfTheWindowIn8MibOldestFirst();
    void theVerdictOfAMemberAsked();
    void aRowAgainstAnOpenSession();
    void aDebugBuildWithTheQaVariableTakesOnlyTheServe();
    void onlyADebugBuildTakesTheQaVariable();
    void whatTheNewMemberAsksAfterAServe();
    void aVoiceNoteIsTakenInOrderAndChecked();
};

void TestAirNewMemberHistory::initTestCase()
{
    const QJsonObject all = vectors();
    QVERIFY2(!all.isEmpty(),
             "tools/history/new_member_history_vectors.json was not read: "
             KHANDAQ_NEW_MEMBER_HISTORY_VECTORS);
    QCOMPARE(stringOf(all, "rule"), QStringLiteral("docs/DESIGN-history-new-members.md"));
    const int total = vectorGroup("packets").size() + vectorGroup("drops").size()
                      + vectorGroup("setting").size()
                      + vectorGroup("candidates").size() + vectorGroup("select").size()
                      + vectorGroup("verdict").size() + vectorGroup("accept").size()
                      + vectorGroup("next").size();
    QCOMPARE(total, allCases);
}

void TestAirNewMemberHistory::theConstantsAreTheContracts()
{
    const QJsonObject c = vectors().value(QStringLiteral("constants")).toObject();
    QCOMPARE(int64Of(c, "windowSeconds"), NewMemberHistory::windowSeconds);
    QCOMPARE(intOf(c, "mostRows"), NewMemberHistory::mostRows);
    QCOMPARE(int64Of(c, "serveBytes"), NewMemberHistory::serveBytes);
    QCOMPARE(intOf(c, "wholeFileMax"), NewMemberHistory::wholeFileMax);
    QCOMPARE(intOf(c, "previewMax"), NewMemberHistory::previewMax);
    QCOMPARE(intOf(c, "previewSideMax"), NewMemberHistory::previewSideMax);
    QCOMPARE(intOf(c, "voiceMax"), NewMemberHistory::voiceMax);
    QCOMPARE(intOf(c, "chunkPayload"), NewMemberHistory::chunkPayload);
    QCOMPARE(int64Of(c, "clockSlackSeconds"), NewMemberHistory::clockSlackSeconds);
    QCOMPARE(int64Of(c, "answerWaitSeconds") * 1000, NewMemberHistory::answerWaitMs);
    QCOMPARE(int64Of(c, "stallSeconds") * 1000, NewMemberHistory::stallMs);
    QCOMPARE(intOf(c, "servesPerAttempt"), NewMemberHistory::servesPerAttempt);
    QCOMPARE(intOf(c, "probesPerAttempt"), NewMemberHistory::probesPerAttempt);
    QCOMPARE(int64Of(c, "attemptHours") * 3600000, NewMemberHistory::attemptMs);
    QCOMPARE(intOf(c, "servesPerHour"), NewMemberHistory::servesPerHour);
    QCOMPARE(intOf(c, "servesPerDay"), NewMemberHistory::servesPerDay);
    QCOMPARE(intOf(c, "batteryMinPercent"), NewMemberHistory::batteryMinPercent);
    QCOMPARE(stringOf(c, "voiceSuffix"), QString::fromLatin1(NewMemberHistory::voiceSuffix));
    QCOMPARE(stringOf(c, "communityChatId"), QString::fromLatin1(Community::chatIdHex));
    const QJsonArray photos = at(c, "photoExtensions").toArray();
    QCOMPARE(photos.size(), NewMemberHistory::photoExtensionCount);
    for (int i = 0; i < photos.size(); ++i) {
        QCOMPARE(photos.at(i).toString(),
                 QString::fromLatin1(NewMemberHistory::photoExtensions[i]));
    }
    const QJsonObject sizes = at(c, "packetSizes").toObject();
    QCOMPARE(intOf(sizes, "request"), NewMemberHistory::requestSize);
    QCOMPARE(intOf(sizes, "answer"), NewMemberHistory::answerSize);
    QCOMPARE(intOf(sizes, "preview"), NewMemberHistory::previewHeader);
    QCOMPARE(intOf(sizes, "voice"), NewMemberHistory::voiceSize);
    QCOMPARE(intOf(sizes, "part"), NewMemberHistory::partHeader);
    QCOMPARE(intOf(sizes, "end"), NewMemberHistory::endSize);
    QCOMPARE(intOf(sizes, "setting"), NewMemberHistory::settingSize);
}

void TestAirNewMemberHistory::everyPacketIsBuiltByteByByteAndReadBack()
{
    const QJsonArray cases = vectorGroup("packets");
    int ran = 0;
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QString id = stringOf(one, "id");
        const QString kind = stringOf(one, "kind");
        const QByteArray built = build(kind, at(one, "fields").toObject());
        QVERIFY2(upperHex(built) == stringOf(one, "hex"),
                 qPrintable(id + QStringLiteral(": built ") + upperHex(built)));
        const QString read = canonical(readJson(kind, built));
        const QString expected = canonical(at(one, "read"));
        QVERIFY2(read == expected,
                 qPrintable(id + QStringLiteral(": read ") + read + QStringLiteral(", not ")
                            + expected));
        ++ran;
    }
    QCOMPARE(ran, cases.size());
    QCOMPARE(ran, packetCases);
}

void TestAirNewMemberHistory::aReceiverDropsWhatTheContractDrops()
{
    const QJsonArray cases = vectorGroup("drops");
    int ran = 0;
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QString id = stringOf(one, "id");
        QByteArray data = hexBytes(one, "hex");
        // The long payloads are given by their length: their first bytes, then a run of zeros.
        data.append(QByteArray(intOf(one, "zeroBytesAfter"), '\0'));
        const QString read = canonical(readJson(stringOf(one, "kind"), data));
        const QString expected = canonical(at(one, "read"));
        QVERIFY2(read == expected,
                 qPrintable(id + QStringLiteral(": read ") + read + QStringLiteral(", not ")
                            + expected));
        ++ran;
    }
    QCOMPARE(ran, cases.size());
    QCOMPARE(ran, dropCases);
}

void TestAirNewMemberHistory::theSettingIsTakenFromTheFounderAloneAndCommunityIsVisible()
{
    const QJsonArray cases = vectorGroup("setting");
    int ran = 0;
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const int after = NewMemberHistory::settingAfter(hexBytes(one, "chatId"),
                                                         isName(stringOf(one, "role"), "founder"),
                                                         hexBytes(one, "hex"),
                                                         settingOf(stringOf(one, "held")));
        QVERIFY2(settingName(after) == stringOf(one, "expect"),
                 qPrintable(stringOf(one, "id") + QStringLiteral(": ") + settingName(after)));
        ++ran;
    }
    QCOMPARE(ran, cases.size());
    QCOMPARE(ran, settingCases);
}

void TestAirNewMemberHistory::theCandidatesAreAskedLowestKeyFirst()
{
    const QJsonArray cases = vectorGroup("candidates");
    int ran = 0;
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        QVector<NewMemberHistory::Peer> peers;
        for (const QJsonValue& item : at(one, "peers").toArray()) {
            const QJsonObject fields = item.toObject();
            NewMemberHistory::Peer peer;
            peer.key = stringOf(fields, "key");
            peer.observer = isName(stringOf(fields, "role"), "observer");
            peer.online = boolOf(fields, "online");
            peer.own = boolOf(fields, "own");
            peers.append(peer);
        }
        QVector<QString> asked;
        for (const QJsonValue& key : at(one, "asked").toArray()) {
            asked.append(key.toString());
        }
        QStringList expected;
        for (const QJsonValue& key : at(one, "expect").toArray()) {
            expected.append(key.toString().toUpper());
        }
        const QStringList got = NewMemberHistory::candidates(peers, asked).toList();
        QVERIFY2(got == expected, qPrintable(stringOf(one, "id") + QStringLiteral(": ")
                                             + got.join(QStringLiteral(" "))));
        ++ran;
    }
    QCOMPARE(ran, cases.size());
    QCOMPARE(ran, candidateCases);
}

void TestAirNewMemberHistory::aServeSendsTheNewestRowsOfTheWindowIn8MibOldestFirst()
{
    const QJsonArray cases = vectorGroup("select");
    int ran = 0;
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QString id = stringOf(one, "id");
        const QJsonArray stored = at(one, "rows").toArray();
        QVector<NewMemberHistory::Row> rows;
        for (int i = 0; i < stored.size(); ++i) {
            const QJsonObject fields = stored.at(i).toObject();
            NewMemberHistory::Row row;
            row.ts = int64Of(fields, "ts");
            row.text = isName(stringOf(fields, "kind"), "text");
            row.bytes = int64Of(fields, "bytes");
            row.filename = stringOf(fields, "filename");
            row.preview = at(fields, "preview").isNull() ? -1 : int64Of(fields, "preview");
            row.firstHand = boolOf(fields, "firstHand");
            row.privateRow = boolOf(fields, "private");
            row.deleted = boolOf(fields, "deleted");
            row.pending = boolOf(fields, "pending");
            row.hasAuthor = !isName(stringOf(fields, "author"), "-1");
            row.tag = i;
            rows.append(row);
        }
        const QJsonObject request = at(one, "request").toObject();
        const NewMemberHistory::Selection got =
            NewMemberHistory::select(rows, int64Of(request, "since"), int64Of(request, "until"),
                                     intOf(request, "most"), int64Of(one, "now"));
        const QJsonObject expect = at(one, "expect").toObject();
        QCOMPARE(got.send.size(), intOf(expect, "rows"));
        QCOMPARE(got.bytes, int64Of(expect, "bytes"));
        QStringList sent;
        for (const NewMemberHistory::Pick& pick : got.send) {
            const QString form = pick.form >= NewMemberHistory::formText
                                         && pick.form <= NewMemberHistory::formPreview
                                     ? QString::fromLatin1(formNames[pick.form])
                                     : QStringLiteral("none");
            sent.append(stringOf(stored.at(static_cast<int>(pick.row.tag)).toObject(), "id")
                        + QStringLiteral(" ") + form + QStringLiteral(" ")
                        + QString::number(pick.bytes));
        }
        QStringList expected;
        for (const QJsonValue& item : at(expect, "send").toArray()) {
            const QJsonObject pick = item.toObject();
            expected.append(stringOf(pick, "id") + QStringLiteral(" ") + stringOf(pick, "form")
                            + QStringLiteral(" ") + QString::number(int64Of(pick, "bytes")));
        }
        QVERIFY2(sent == expected, qPrintable(id + QStringLiteral(": ")
                                              + sent.join(QStringLiteral(", "))));
        ++ran;
    }
    QCOMPARE(ran, cases.size());
    QCOMPARE(ran, selectCases);
}

void TestAirNewMemberHistory::theVerdictOfAMemberAsked()
{
    const QJsonArray cases = vectorGroup("verdict");
    int ran = 0;
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QJsonObject fields = at(one, "state").toObject();
        NewMemberHistory::ServerState state;
        state.setting = settingOf(stringOf(fields, "setting"));
        state.servingNow = boolOf(fields, "servingNow");
        state.lastHour = intOf(fields, "lastHour");
        state.lastDay = intOf(fields, "lastDay");
        state.servedAskerToday = boolOf(fields, "servedAskerToday");
        state.phone = boolOf(fields, "phone");
        state.charging = boolOf(fields, "charging");
        state.battery = intOf(fields, "battery");
        state.saver = boolOf(fields, "saver");
        state.rowsInWindow = intOf(fields, "rowsInWindow");
        const int got = NewMemberHistory::verdict(state);
        QVERIFY2(got >= 0 && got <= NewMemberHistory::verdictNothing
                     && isName(stringOf(one, "expect"), verdictNames[got]),
                 qPrintable(stringOf(one, "id") + QStringLiteral(": ") + QString::number(got)));
        ++ran;
    }
    QCOMPARE(ran, cases.size());
    QCOMPARE(ran, verdictCases);
}

void TestAirNewMemberHistory::aRowAgainstAnOpenSession()
{
    const QJsonArray cases = vectorGroup("accept");
    int ran = 0;
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const int got = NewMemberHistory::accept(boolOf(one, "sessionOpen"),
                                                 boolOf(one, "fromServer"),
                                                 int64Of(one, "since"), int64Of(one, "now"),
                                                 int64Of(one, "ts"));
        QVERIFY2(got >= NewMemberHistory::acceptToday && got <= NewMemberHistory::acceptDrop
                     && isName(stringOf(one, "expect"), acceptNames[got]),
                 qPrintable(stringOf(one, "id") + QStringLiteral(": ") + QString::number(got)));
        ++ran;
    }
    QCOMPARE(ran, cases.size());
    QCOMPARE(ran, acceptCases);
}

/**
 * KHANDAQ (05.12.2026, QA): a Debug build run with KHANDAQ_QA_NO_RECENT_SYNC drops a history row
 * that no open serve takes (and Core asks nobody for 01 01), so a live check sees only what a serve
 * brought; without it such a row is left to today's window, as ever. A Release build ignores the
 * variable (onlyADebugBuildTakesTheQaVariable). This test is built the way its build is (NDEBUG),
 * as the app is.
 */
void TestAirNewMemberHistory::aDebugBuildWithTheQaVariableTakesOnlyTheServe()
{
#ifdef NDEBUG
    constexpr bool debugBuild = false;
#else
    constexpr bool debugBuild = true;
#endif
    const QByteArray kept = qgetenv(NewMemberHistory::qaNoRecentSyncVariable);
    qputenv(NewMemberHistory::qaNoRecentSyncVariable, QByteArrayLiteral("1"));
    QCOMPARE(NewMemberHistory::qaSkipsRecentSyncHere(), debugBuild);
    QCOMPARE(NewMemberHistory::acceptOfNoServeHere(),
             debugBuild ? NewMemberHistory::acceptDrop : NewMemberHistory::acceptToday);

    // Without it, a row of no serve is left to today's window.
    qunsetenv(NewMemberHistory::qaNoRecentSyncVariable);
    QVERIFY(!NewMemberHistory::qaSkipsRecentSyncHere());
    QCOMPARE(NewMemberHistory::acceptOfNoServeHere(), NewMemberHistory::acceptToday);
    if (!kept.isNull()) {
        qputenv(NewMemberHistory::qaNoRecentSyncVariable, kept);
    }
}

/** KHANDAQ (05.12.2026, QA): the variable counts in a Debug build only, and only when set. */
void TestAirNewMemberHistory::onlyADebugBuildTakesTheQaVariable()
{
    QVERIFY(NewMemberHistory::qaSkipsRecentSync(true, QByteArrayLiteral("1")));
    QVERIFY(NewMemberHistory::qaSkipsRecentSync(true, QByteArrayLiteral("yes")));
    QVERIFY(!NewMemberHistory::qaSkipsRecentSync(true, QByteArray()));
    QVERIFY(!NewMemberHistory::qaSkipsRecentSync(true, QByteArrayLiteral("0")));
    // A Release build, whatever the environment says.
    QVERIFY(!NewMemberHistory::qaSkipsRecentSync(false, QByteArrayLiteral("1")));
    QVERIFY(!NewMemberHistory::qaSkipsRecentSync(false, QByteArrayLiteral("yes")));
    QVERIFY(!NewMemberHistory::qaSkipsRecentSync(false, QByteArray()));
}

void TestAirNewMemberHistory::whatTheNewMemberAsksAfterAServe()
{
    const QJsonArray cases = vectorGroup("next");
    int ran = 0;
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QJsonObject fields = at(one, "request").toObject();
        NewMemberHistory::Request current;
        current.ok = true;
        current.session = 7;
        current.since = int64Of(fields, "since");
        current.until = int64Of(fields, "until");
        current.most = intOf(fields, "most");
        const QString status = stringOf(one, "status");
        const NewMemberHistory::Request nextRequest = NewMemberHistory::next(
            current,
            isName(status, "complete")
                ? NewMemberHistory::statusComplete
                : isName(status, "stopped") ? NewMemberHistory::statusStopped
                                            : NewMemberHistory::statusCut,
            intOf(one, "got"), int64Of(one, "newest"), intOf(one, "answerRows"),
            int64Of(one, "coverFrom"), intOf(one, "servesDone"), intOf(one, "probesDone"));
        QJsonObject asked;
        if (nextRequest.ok) {
            QCOMPARE(nextRequest.session, current.session);
            asked.insert(QStringLiteral("since"), nextRequest.since);
            asked.insert(QStringLiteral("until"), nextRequest.until);
            asked.insert(QStringLiteral("most"), nextRequest.most);
        }
        const QString got = nextRequest.ok ? canonical(asked) : canonical(QJsonValue());
        const QString expected = canonical(at(one, "expect"));
        QVERIFY2(got == expected, qPrintable(stringOf(one, "id") + QStringLiteral(": ") + got
                                             + QStringLiteral(", not ") + expected));
        ++ran;
    }
    QCOMPARE(ran, cases.size());
    QCOMPARE(ran, nextCases);
}

void TestAirNewMemberHistory::aVoiceNoteIsTakenInOrderAndChecked()
{
    // Not a case of the vectors: rule 26 and rule 32 on the parts of a note, as Android's client
    // takes them. 100,000 bytes go in 3 parts.
    QByteArray whole;
    for (int i = 0; i < 100000; ++i) {
        whole.append(static_cast<char>(i % 251));
    }
    const NewMemberHistory::Voice head = voiceHead(whole);
    QCOMPARE(head.chunks, 3);
    QVERIFY(NewMemberHistory::readVoice(NewMemberHistory::voice(head)).ok);

    NewMemberHistory::VoiceAssembly note;
    note.head = head;
    QCOMPARE(takeIndex(note, head, whole, 0), NewMemberHistory::partTaken);
    QCOMPARE(takeIndex(note, head, whole, 1), NewMemberHistory::partTaken);
    QCOMPARE(takeIndex(note, head, whole, 2), NewMemberHistory::partWhole);
    QCOMPARE(note.bytes, whole);

    // A part out of order drops the note, and what follows it finds none.
    note = NewMemberHistory::VoiceAssembly();
    note.head = head;
    QCOMPARE(takeIndex(note, head, whole, 0), NewMemberHistory::partTaken);
    QCOMPARE(takeIndex(note, head, whole, 2), NewMemberHistory::partDropped);
    QCOMPARE(takeIndex(note, head, whole, 1), NewMemberHistory::partIgnored);

    // A part of another note, or of another session, leaves the note as it is.
    note = NewMemberHistory::VoiceAssembly();
    note.head = head;
    NewMemberHistory::Part other = partOf(head, whole, 0);
    other.msgId = QByteArray(32, '\xB2');
    QCOMPARE(NewMemberHistory::takePart(&note, other), NewMemberHistory::partIgnored);
    other = partOf(head, whole, 0);
    other.session = 8;
    QCOMPARE(NewMemberHistory::takePart(&note, other), NewMemberHistory::partIgnored);
    QCOMPARE(takeIndex(note, head, whole, 0), NewMemberHistory::partTaken);

    // A part shorter than chunkPayload before the last drops the note.
    note = NewMemberHistory::VoiceAssembly();
    note.head = head;
    NewMemberHistory::Part shorter = partOf(head, whole, 0);
    shorter.payload.chop(1);
    QCOMPARE(NewMemberHistory::takePart(&note, shorter), NewMemberHistory::partDropped);

    // Bytes whose SHA-256 is not the one announced: dropped at the last part.
    QByteArray forged = whole;
    forged[50000] = static_cast<char>(forged.at(50000) ^ 0x01);
    note = NewMemberHistory::VoiceAssembly();
    note.head = head;
    QCOMPARE(takeIndex(note, head, forged, 0), NewMemberHistory::partTaken);
    QCOMPARE(takeIndex(note, head, forged, 1), NewMemberHistory::partTaken);
    QCOMPARE(takeIndex(note, head, forged, 2), NewMemberHistory::partDropped);
    QVERIFY(!NewMemberHistory::voiceMatches(head, forged));
    QVERIFY(NewMemberHistory::voiceMatches(head, whole));
}

QTEST_GUILESS_MAIN(TestAirNewMemberHistory)
#include "airnewmemberhistory_test.moc"
