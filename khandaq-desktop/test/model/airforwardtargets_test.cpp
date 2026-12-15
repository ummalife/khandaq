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

// KHANDAQ (inbox #122): a forward to several chats, against the cases every client reads, where
// the repository keeps them (tools/forward-targets/forward_target_vectors.json), then what the
// window does round them: every chat chosen gets its pieces once, a chat that fails is named.

#include "src/model/air/airforwardtargets.h"
#include "src/model/air/airmedia.h"
#include "src/model/names/namerules.h"
#include "src/widget/air/airstrings.h"

#include <QFile>
#include <QFileInfo>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QTranslator>
#include <QtTest/QtTest>

#include <map>
#include <memory>

#ifndef KHANDAQ_FORWARD_TARGET_VECTORS
#error "KHANDAQ_FORWARD_TARGET_VECTORS names tools/forward-targets/forward_target_vectors.json (cmake/Testing.cmake)"
#endif

using namespace Air;

namespace {
QJsonObject vectors()
{
    QFile file(QStringLiteral(KHANDAQ_FORWARD_TARGET_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

QString textIn(const QJsonObject& object, const char* name)
{
    return object.value(QLatin1String(name)).toString();
}

QStringList idsIn(const QJsonArray& array)
{
    QStringList ids;
    for (const QJsonValue& value : array) {
        ids.append(value.toString());
    }
    return ids;
}

ForwardChat::Gone goneOf(const QJsonValue& value)
{
    const QString gone = value.toString();
    if (gone == QLatin1String("left")) {
        return ForwardChat::Gone::Left;
    }
    if (gone == QLatin1String("blocked")) {
        return ForwardChat::Gone::Blocked;
    }
    if (gone == QLatin1String("request")) {
        return ForwardChat::Gone::Request;
    }
    if (gone == QLatin1String("conference")) {
        return ForwardChat::Gone::Conference;
    }
    if (gone == QLatin1String("relay")) {
        return ForwardChat::Gone::Relay;
    }
    return ForwardChat::Gone::None;
}

/** A chat of the vectors as the list of this desktop has it (Air::Entry). */
ForwardChat chatOf(const QJsonObject& object)
{
    ForwardChat chat;
    chat.entry.id = textIn(object, "id");
    chat.entry.title = textIn(object, "title");
    chat.entry.pinned = object.value(QLatin1String("pinned")).toBool();
    chat.entry.pinIndex = object.value(QLatin1String("pinIndex")).toInt();
    chat.entry.activity = static_cast<qint64>(object.value(QLatin1String("latestMs")).toDouble());
    const QString kind = textIn(object, "kind");
    if (kind == QLatin1String("saved")) {
        chat.entry.kind = EntryKind::Saved;
    } else if (kind == QLatin1String("group")) {
        chat.entry.kind = EntryKind::Group;
    } else {
        chat.entry.kind = chat.entry.activity > 0 ? EntryKind::Direct : EntryKind::Contact;
    }
    chat.refusal = textIn(object, "refusal");
    chat.gone = goneOf(object.value(QLatin1String("gone")));
    return chat;
}

QVector<ForwardChat> chatsOf(const QJsonArray& array)
{
    QVector<ForwardChat> chats;
    for (const QJsonValue& value : array) {
        chats.append(chatOf(value.toObject()));
    }
    return chats;
}

QString saidOf(ForwardTap tap)
{
    switch (tap) {
    case ForwardTap::Marked:
        return QStringLiteral("marked");
    case ForwardTap::Unmarked:
        return QStringLiteral("unmarked");
    case ForwardTap::Full:
        return QStringLiteral("full");
    case ForwardTap::Dimmed:
        return QStringLiteral("dimmed");
    }
    return QString();
}

ForwardFacts::Kind factKindOf(const QString& kind)
{
    if (kind == QLatin1String("file")) {
        return ForwardFacts::Kind::File;
    }
    if (kind == QLatin1String("album")) {
        return ForwardFacts::Kind::Album;
    }
    if (kind == QLatin1String("location")) {
        return ForwardFacts::Kind::Location;
    }
    return ForwardFacts::Kind::Text;
}

/** A plan as the vectors write it, with the messages by their ids. */
QJsonObject jsonOf(const ForwardPlan& plan, const QStringList& messageIds)
{
    QJsonArray chats;
    for (const ForwardChatPlan& chat : plan.chats) {
        QJsonArray sends;
        for (const ForwardSend& send : chat.sends) {
            QJsonObject one;
            switch (send.kind) {
            case ForwardSend::Kind::Comment:
                one.insert(QStringLiteral("send"), QStringLiteral("comment"));
                one.insert(QStringLiteral("words"), send.words);
                break;
            case ForwardSend::Kind::Text:
                one.insert(QStringLiteral("send"), QStringLiteral("text"));
                one.insert(QStringLiteral("message"), messageIds.value(send.message));
                one.insert(QStringLiteral("header"),
                           send.toSaved ? QStringLiteral("saved") : QStringLiteral("people"));
                break;
            case ForwardSend::Kind::File:
                one.insert(QStringLiteral("send"), QStringLiteral("file"));
                one.insert(QStringLiteral("message"), messageIds.value(send.message));
                break;
            case ForwardSend::Kind::Album:
                one.insert(QStringLiteral("send"), QStringLiteral("album"));
                one.insert(QStringLiteral("message"), messageIds.value(send.message));
                break;
            }
            sends.append(one);
        }
        QJsonObject one;
        one.insert(QStringLiteral("id"), chat.id);
        one.insert(QStringLiteral("sends"), sends);
        chats.append(one);
    }
    QJsonObject json;
    json.insert(QStringLiteral("chats"), chats);
    json.insert(QStringLiteral("deleted"), plan.deleted);
    return json;
}

QJsonObject jsonOf(const ForwardResult& result)
{
    QJsonArray lines;
    for (const ForwardToastLine& line : result.lines) {
        switch (line.kind) {
        case ForwardToastLine::Kind::Forwarded:
            lines.append(QJsonArray{QStringLiteral("forwarded"), line.count});
            break;
        case ForwardToastLine::Kind::NotSent:
            lines.append(QJsonArray{QStringLiteral("notSent"), line.title, line.refusal});
            break;
        case ForwardToastLine::Kind::Deleted:
            lines.append(QJsonArray{QStringLiteral("deleted")});
            break;
        }
    }
    QJsonObject json;
    json.insert(QStringLiteral("open"),
                result.open.isEmpty() ? QJsonValue(QJsonValue::Null) : QJsonValue(result.open));
    json.insert(QStringLiteral("lines"), lines);
    json.insert(QStringLiteral("held"), result.held);
    json.insert(QStringLiteral("sound"), result.sound);
    return json;
}

void addCases(const char* section)
{
    QTest::addColumn<QJsonObject>("item");
    for (const QJsonValue& value : vectors().value(QLatin1String(section)).toArray()) {
        const QJsonObject item = value.toObject();
        const QString tag = textIn(item, "letter") + QStringLiteral(": ") + textIn(item, "says");
        QTest::newRow(qPrintable(tag)) << item;
    }
}

ForwardItem textItem(const QString& name, const QString& words)
{
    ForwardItem item;
    item.row.ownName = name;
    item.row.text = words;
    return item;
}
} // namespace

class TestAirForwardTargets : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void cleanup();
    void everyRowCase_data();
    void everyRowCase();
    void everyChooseCase_data();
    void everyChooseCase();
    void everyPlanCase_data();
    void everyPlanCase();
    void everyResultCase_data();
    void everyResultCase();
    void theCapIsTheOneOfTheRule();
    void aForwardGoesToEveryChatChosenEachOnce();
    void aChatThatFailsIsNamedAndTheOthersGetTheirs();
    void anAlbumGoesAsOneAlbumWithItsCaption();
    void aFileGoesUnderTheNameItCameWith();
    void theWordsOfTheForwardAreTranslated();
    void aPersonalSendGoesToOnePersonAFriendNotBlocked();
    void aForwardedFileGoesWithTheLineItsRowWrites();

private:
    void use(const QString& language);
    std::unique_ptr<QTranslator> translator;
};

void TestAirForwardTargets::initTestCase()
{
    Q_INIT_RESOURCE(translations);
    const QJsonObject doc = vectors();
    QVERIFY2(!doc.value(QStringLiteral("rows")).toArray().isEmpty(),
             "the vectors were not read: " KHANDAQ_FORWARD_TARGET_VECTORS);
}

void TestAirForwardTargets::cleanup()
{
    if (translator) {
        QCoreApplication::removeTranslator(translator.get());
        translator.reset();
    }
}

void TestAirForwardTargets::use(const QString& language)
{
    cleanup();
    translator.reset(new QTranslator);
    QVERIFY2(translator->load(language, QStringLiteral(":translations/")), qPrintable(language));
    QCoreApplication::installTranslator(translator.get());
}

void TestAirForwardTargets::everyRowCase_data()
{
    addCases("rows");
}

void TestAirForwardTargets::everyRowCase()
{
    QFETCH(QJsonObject, item);
    const QVector<ForwardChat> chats = chatsOf(item.value(QStringLiteral("chats")).toArray());
    const QString privateOf = item.value(QStringLiteral("privateOf")).toString();
    QJsonArray rows;
    for (const ForwardChat& chat : forwardRows(chats, privateOf, textIn(item, "query"))) {
        rows.append(QJsonObject{{QStringLiteral("id"), chat.entry.id},
                                {QStringLiteral("dimmed"), !chat.refusal.isEmpty()}});
    }
    const QJsonObject expect = item.value(QStringLiteral("expect")).toObject();
    QCOMPARE(rows, expect.value(QStringLiteral("rows")).toArray());
    QCOMPARE(forwardMarked(idsIn(item.value(QStringLiteral("chosen")).toArray()), chats, privateOf),
             idsIn(expect.value(QStringLiteral("chosen")).toArray()));
}

void TestAirForwardTargets::everyChooseCase_data()
{
    addCases("choose");
}

void TestAirForwardTargets::everyChooseCase()
{
    QFETCH(QJsonObject, item);
    const QVector<ForwardChat> chats = chatsOf(item.value(QStringLiteral("chats")).toArray());
    std::map<QString, ForwardChat> byId;
    for (const ForwardChat& chat : chats) {
        byId.emplace(chat.entry.id, chat);
    }
    const QJsonArray expect = item.value(QStringLiteral("expect")).toArray();
    const QStringList taps = idsIn(item.value(QStringLiteral("taps")).toArray());
    QCOMPARE(taps.size(), expect.size());
    QStringList chosen;
    for (int i = 0; i < taps.size(); ++i) {
        const QJsonObject step = expect.at(i).toObject();
        const QString said = saidOf(forwardTap(&chosen, byId.at(taps.at(i))));
        QCOMPARE(said, textIn(step, "said"));
        QCOMPARE(chosen, idsIn(step.value(QStringLiteral("chosen")).toArray()));
    }
}

void TestAirForwardTargets::everyPlanCase_data()
{
    addCases("plan");
}

void TestAirForwardTargets::everyPlanCase()
{
    QFETCH(QJsonObject, item);
    QStringList chosen;
    for (const QJsonValue& value : item.value(QStringLiteral("chosen")).toArray()) {
        chosen.append(textIn(value.toObject(), "id"));
    }
    QVector<ForwardFacts> facts;
    QStringList messageIds;
    for (const QJsonValue& value : item.value(QStringLiteral("messages")).toArray()) {
        const QJsonObject message = value.toObject();
        ForwardFacts one;
        one.kind = factKindOf(textIn(message, "kind"));
        one.gone = message.value(QStringLiteral("gone")).toBool();
        facts.append(one);
        messageIds.append(textIn(message, "id"));
    }
    const ForwardPlan plan = forwardPlan(chosen, facts, textIn(item, "comment"));
    QCOMPARE(jsonOf(plan, messageIds), item.value(QStringLiteral("expect")).toObject());
}

void TestAirForwardTargets::everyResultCase_data()
{
    addCases("result");
}

void TestAirForwardTargets::everyResultCase()
{
    QFETCH(QJsonObject, item);
    QVector<ForwardOutcome> outcomes;
    for (const QJsonValue& value : item.value(QStringLiteral("outcomes")).toArray()) {
        const QJsonObject one = value.toObject();
        ForwardOutcome outcome;
        outcome.id = textIn(one, "id");
        outcome.title = textIn(one, "title");
        outcome.went = one.value(QStringLiteral("went")).toBool();
        outcome.refusal = textIn(one, "refusal");
        outcomes.append(outcome);
    }
    const ForwardResult result =
        forwardResult(outcomes, item.value(QStringLiteral("deleted")).toInt());
    QCOMPARE(jsonOf(result), item.value(QStringLiteral("expect")).toObject());
}

void TestAirForwardTargets::theCapIsTheOneOfTheRule()
{
    QCOMPARE(forwardMaxChats, vectors().value(QStringLiteral("maxChats")).toInt());
    // The words write the number, so the cap and its words change together.
    QVERIFY(AirStrings::text(AirStrings::Text::ForwardFull).contains(QString::number(forwardMaxChats)));
}

/**
 * The window hands each chat its pieces through the chat's own send path (Widget::sendForward,
 * GenericChatForm::takeForward): a fake one here counts what it is handed.
 */
void TestAirForwardTargets::aForwardGoesToEveryChatChosenEachOnce()
{
    const QVector<ForwardItem> items{textItem(QStringLiteral("Bilal"), QStringLiteral("Salam"))};
    const QStringList chosen{QStringLiteral("f:A1"), QStringLiteral("saved"), QStringLiteral("c:0C")};
    const ForwardPlan plan =
        forwardPlan(chosen, forwardFactsOf(items, nullptr), QStringLiteral("  Look  "));
    std::map<QString, QVector<ForwardPiece>> handed;
    int calls = 0;
    const QVector<ForwardOutcome> outcomes =
        forwardEach(plan, items, englishForwardWords(),
                    [&](const QString& id, const QVector<ForwardPiece>& pieces) {
                        ++calls;
                        handed[id] = pieces;
                        ForwardOutcome outcome;
                        outcome.went = true;
                        return outcome;
                    });
    QCOMPARE(calls, 3);
    QCOMPARE(static_cast<int>(handed.size()), 3);
    QCOMPARE(outcomes.size(), 3);
    for (int i = 0; i < chosen.size(); ++i) {
        QCOMPARE(outcomes.at(i).id, chosen.at(i));
        const QVector<ForwardPiece>& pieces = handed.at(chosen.at(i));
        // The comment first, trimmed, then the message.
        QCOMPARE(pieces.size(), 2);
        QCOMPARE(pieces.first().text, QStringLiteral("Look"));
    }
    // To people under the name of its author; into Saved Messages too, as theirs.
    const QString header = forwardMark() + QStringLiteral("Forwarded from ")
                           + Names::isolate(QStringLiteral("Bilal")) + QStringLiteral("\nSalam");
    QCOMPARE(handed.at(QStringLiteral("f:A1")).last().text, header);
    QCOMPARE(handed.at(QStringLiteral("saved")).last().text, header);
    const ForwardResult result = forwardResult(outcomes, 0);
    QVERIFY(result.open.isEmpty());
    QCOMPARE(result.lines.size(), 1);
    QCOMPARE(result.lines.first().count, 3);
    QVERIFY(result.sound);
    QVERIFY(!result.held);
}

void TestAirForwardTargets::aChatThatFailsIsNamedAndTheOthersGetTheirs()
{
    const QVector<ForwardItem> items{textItem(QStringLiteral("Bilal"), QStringLiteral("Salam"))};
    const QStringList chosen{QStringLiteral("c:0C"), QStringLiteral("f:A1")};
    const ForwardPlan plan = forwardPlan(chosen, forwardFactsOf(items, nullptr), QString());
    QStringList taken;
    QVector<ForwardOutcome> outcomes =
        forwardEach(plan, items, englishForwardWords(),
                    [&](const QString& id, const QVector<ForwardPiece>&) {
                        ForwardOutcome outcome;
                        if (id == QLatin1String("c:0C")) {
                            outcome.title = QStringLiteral("Lessons");
                            outcome.refusal = AirStrings::text(AirStrings::Text::ForwardReadOnly);
                        } else {
                            taken.append(id);
                            outcome.title = QStringLiteral("Amina");
                            outcome.went = true;
                        }
                        return outcome;
                    });
    QCOMPARE(taken, QStringList{QStringLiteral("f:A1")});
    const ForwardResult result = forwardResult(outcomes, 0);
    QVERIFY(result.held);
    QVERIFY(result.sound);
    QCOMPARE(AirStrings::forwardToastText(result.lines),
             QStringLiteral("Forwarded to chats: 1\nNot sent to %1: Read only")
                 .arg(Names::isolate(QStringLiteral("Lessons"))));
    // A title with "%2" in it stays a title.
    outcomes.first().title = QStringLiteral("100%2");
    QCOMPARE(AirStrings::forwardToastText(forwardResult(outcomes, 0).lines).split(QLatin1Char('\n')).last(),
             QStringLiteral("Not sent to ") + Names::isolate(QStringLiteral("100%2"))
                 + QStringLiteral(": Read only"));
}

/**
 * KHANDAQ (15.12.2026, DESIGN-forward-multi.md section 3): a forwarded file goes under the name it
 * came with, never the one this device keeps it under: a group's voice note whose name was taken
 * is kept as "voice_1A2B3C4D.file (1).m4a", which is no voice note's name. A name that could step
 * out of a folder gives the name on the disk.
 */
void TestAirForwardTargets::aFileGoesUnderTheNameItCameWith()
{
    const QString kept = QStringLiteral("/home/a/Downloads/voice_1A2B3C4D.file (1).m4a");
    const QString name = QStringLiteral("voice_1A2B3C4D.file.m4a");
    QCOMPARE(forwardFileName(name, kept), name);
    QVERIFY(Air::isVoiceNote(forwardFileName(name, kept)));
    QVERIFY(!Air::isVoiceNote(QFileInfo(kept).fileName()));
    const QString onDisk = QStringLiteral("voice_1A2B3C4D.file (1).m4a");
    const QStringList unsafe{QString(),
                             QStringLiteral("."),
                             QStringLiteral("../voice.file.m4a"),
                             QStringLiteral("a/voice.file.m4a"),
                             QStringLiteral("a\\voice.file.m4a"),
                             QStringLiteral("voice..file.m4a")};
    for (const QString& bad : unsafe) {
        QCOMPARE(forwardFileName(bad, kept), onDisk);
    }

    ForwardItem file;
    file.filePath = kept;
    file.fileName = name;
    ForwardItem unnamed;
    unnamed.filePath = QStringLiteral("/home/a/Downloads/plan.pdf");
    const QVector<ForwardItem> items{file, unnamed};
    const ForwardPlan plan =
        forwardPlan({QStringLiteral("c:0C")}, forwardFactsOf(items, nullptr), QString());
    const QVector<ForwardPiece> pieces =
        forwardPieces(plan.chats.first(), items, englishForwardWords());
    QCOMPARE(pieces.size(), 2);
    QCOMPARE(pieces.at(0).paths, QStringList{kept});
    QCOMPARE(pieces.at(0).names, QStringList{name});
    // A file whose name is not known goes under the name of its path.
    QVERIFY(pieces.at(1).names.isEmpty());
}

void TestAirForwardTargets::anAlbumGoesAsOneAlbumWithItsCaption()
{
    ForwardItem album;
    album.row.text = QStringLiteral("Our trip");
    album.albumPaths = QStringList{QStringLiteral("/tmp/a.jpg"), QStringLiteral("/tmp/b.mp4")};
    const QVector<ForwardItem> items{album};
    const ForwardPlan plan =
        forwardPlan({QStringLiteral("c:0C")}, forwardFactsOf(items, nullptr), QString());
    const QVector<ForwardPiece> pieces =
        forwardPieces(plan.chats.first(), items, englishForwardWords());
    QCOMPARE(pieces.size(), 1);
    QCOMPARE(pieces.first().kind, ForwardPiece::Kind::Album);
    QCOMPARE(pieces.first().paths, album.albumPaths);
    // Its caption without a header, as an album sent from here has it.
    QCOMPARE(pieces.first().text, QStringLiteral("Our trip"));
    // A message deleted since the picker opened is left out and counted.
    const ForwardPlan none =
        forwardPlan({QStringLiteral("c:0C")},
                    forwardFactsOf(items, [](const ForwardItem&) { return false; }), QString());
    QVERIFY(none.chats.isEmpty());
    QCOMPARE(none.deleted, 1);
}

void TestAirForwardTargets::theWordsOfTheForwardAreTranslated()
{
    // The words of docs/DESIGN-forward-multi.md section 9, in the four languages.
    struct Words
    {
        const char* language;
        QString done;
        QString full;
        QString notSent;
        QString comment;
    };
    const QVector<Words> all{
        {"en", QStringLiteral("Forwarded to chats: %1"), QStringLiteral("You can choose up to 20 chats"),
         QStringLiteral("Not sent to %1: %2"), QStringLiteral("Add a comment")},
        {"ru", QStringLiteral("Переслано в чаты: %1"),
         QStringLiteral("Можно выбрать не больше 20 чатов"),
         QStringLiteral("Не отправлено в %1: %2"), QStringLiteral("Добавить комментарий")},
        {"ar", QStringLiteral("تمت إعادة التوجيه إلى الدردشات: %1"),
         QStringLiteral("يمكنك اختيار 20 دردشة كحد أقصى"), QStringLiteral("لم يُرسل إلى %1: %2"),
         QStringLiteral("أضف تعليقًا")},
        {"zh_CN", QStringLiteral("已转发到聊天：%1"), QStringLiteral("最多可选择 20 个聊天"),
         QStringLiteral("未发送到 %1：%2"), QStringLiteral("添加评论")},
    };
    for (const Words& words : all) {
        use(QString::fromLatin1(words.language));
        QCOMPARE(AirStrings::text(AirStrings::Text::ForwardDone), words.done);
        // The count in the digits of the language of the app.
        ForwardToastLine done;
        done.count = 3;
        QCOMPARE(AirStrings::forwardToastText({done}), words.done.arg(AirStrings::appNumber(3)));
        QCOMPARE(AirStrings::text(AirStrings::Text::ForwardFull), words.full);
        QCOMPARE(AirStrings::text(AirStrings::Text::ForwardNotSent), words.notSent);
        QCOMPARE(AirStrings::text(AirStrings::Text::ForwardComment), words.comment);
    }
}

/**
 * KHANDAQ (task 14, desktop part 2, docs/LARGE-FILES.md section 3): Send in a personal chat picks
 * one person, and sends only to a friend this device did not block.
 */
void TestAirForwardTargets::aPersonalSendGoesToOnePersonAFriendNotBlocked()
{
    ForwardChat amina;
    amina.entry.id = QStringLiteral("f:AA");
    ForwardChat yusuf;
    yusuf.entry.id = QStringLiteral("f:BB");
    ForwardChat away;
    away.entry.id = QStringLiteral("f:CC");
    away.refusal = QStringLiteral("Read only");
    QStringList chosen;
    QCOMPARE(oneChatTap(&chosen, amina), ForwardTap::Marked);
    QCOMPARE(chosen, QStringList{amina.entry.id});
    // Another moves the mark; one that takes nothing leaves it where it is.
    QCOMPARE(oneChatTap(&chosen, yusuf), ForwardTap::Marked);
    QCOMPARE(chosen, QStringList{yusuf.entry.id});
    QCOMPARE(oneChatTap(&chosen, away), ForwardTap::Dimmed);
    QCOMPARE(chosen, QStringList{yusuf.entry.id});
    QCOMPARE(oneChatTap(&chosen, yusuf), ForwardTap::Unmarked);
    QVERIFY(chosen.isEmpty());

    QVERIFY(takesPersonalSend(true, false));
    QVERIFY(!takesPersonalSend(true, true));
    QVERIFY(!takesPersonalSend(false, false));
    QVERIFY(!takesPersonalSend(false, true));
}

/**
 * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): each chat gets a forwarded
 * file and album with its line, the header its row writes from the line it came with and the words
 * of its caption; a file of ours goes into Saved Messages with its caption alone, and a file handed
 * from another program goes with none.
 */
void TestAirForwardTargets::aForwardedFileGoesWithTheLineItsRowWrites()
{
    ForwardItem photo = textItem(QStringLiteral("Amina"), QStringLiteral("The sea"));
    photo.filePath = QStringLiteral("/tmp/sea.jpg");
    photo.entries = {4, 5};
    photo.line = forwardMark() + QStringLiteral("Forwarded from Omar\nThe sea");
    ForwardItem ours = textItem(QStringLiteral("Ibrahim"), QString());
    ours.row.ours = true;
    ours.filePath = QStringLiteral("/tmp/voice_1.file.m4a");
    ours.entries = {6};
    ForwardItem album = textItem(QStringLiteral("Amina"), QStringLiteral("Our trip"));
    album.albumPaths = QStringList{QStringLiteral("/tmp/a.jpg"), QStringLiteral("/tmp/b.jpg")};
    album.entries = {7, 8, 9};
    ForwardItem shared;
    shared.filePath = QStringLiteral("/tmp/plan.pdf");
    const QVector<ForwardItem> items{photo, ours, album, shared};
    const ForwardPlan plan = forwardPlan({QStringLiteral("f:A1"), QStringLiteral("saved")},
                                         forwardFactsOf(items, nullptr), QString());
    QCOMPARE(plan.chats.size(), 2);
    const QString amina =
        forwardMark() + QStringLiteral("Forwarded from ") + Names::isolate(QStringLiteral("Amina"));
    const QString ibrahim = forwardMark() + QStringLiteral("Forwarded from ")
                            + Names::isolate(QStringLiteral("Ibrahim"));

    const QVector<ForwardPiece> toPeople =
        forwardPieces(plan.chats.at(0), items, englishForwardWords());
    QCOMPARE(toPeople.size(), 4);
    // A forward that came names the one it came from, whatever its line says; the caption after it.
    QCOMPARE(toPeople.at(0).line, amina + QStringLiteral("\nThe sea"));
    QCOMPARE(toPeople.at(0).text, QStringLiteral("The sea"));
    // Ours under our name, the header alone; an album with the words of its caption.
    QCOMPARE(toPeople.at(1).line, ibrahim);
    QCOMPARE(toPeople.at(2).line, amina + QStringLiteral("\nOur trip"));
    // A file handed from another program says nothing of a forward.
    QVERIFY(toPeople.at(3).line.isEmpty());

    const QVector<ForwardPiece> toSaved =
        forwardPieces(plan.chats.at(1), items, englishForwardWords());
    QCOMPARE(toSaved.size(), 4);
    QCOMPARE(toSaved.at(0).line, amina + QStringLiteral("\nThe sea"));
    // Ours goes into Saved Messages with no line.
    QVERIFY(toSaved.at(1).line.isEmpty());
    for (const ForwardPiece& piece : toPeople) {
        if (!piece.line.isEmpty()) {
            QVERIFY(!forwardLineHeaders(piece.line).said.isEmpty());
        }
    }
}

QTEST_GUILESS_MAIN(TestAirForwardTargets)
#include "airforwardtargets_test.moc"
