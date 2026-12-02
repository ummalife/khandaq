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

// KHANDAQ (02.12.2026, inbox #115): whom the head of a reply names: the cases the clients share,
// read where the repository keeps them ("heads" in tools/replies/reply_vectors.json), as far as
// they hold without a transcript (test_chatreplycaption draws them), then what those do not say.

#include "src/model/air/airreplyheads.h"
#include "src/model/air/airmodel.h"
#include "src/model/names/namerules.h"

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QtTest/QtTest>

#ifndef KHANDAQ_REPLY_VECTORS
#error "KHANDAQ_REPLY_VECTORS names tools/replies/reply_vectors.json (cmake/Testing.cmake)"
#endif

using namespace Air;
using Kind = QuotedAuthor::Kind;

namespace {
const QString me =
    QStringLiteral("A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1AAAA0001");
const QString amina =
    QStringLiteral("B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2BBBB0002");
const QString bilal =
    QStringLiteral("C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3CCCC0003");
const QString other =
    QStringLiteral("D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4DDDD0004");
constexpr qint64 t0 = 1795870000000LL;

QJsonObject heads()
{
    QFile file(QStringLiteral(KHANDAQ_REPLY_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object().value(QStringLiteral("heads")).toObject();
}

QStringList wordsIn(const QJsonObject& object, const QString& name)
{
    QStringList words;
    for (const QJsonValue& value : object.value(name).toArray()) {
        words.append(value.toString());
    }
    return words;
}

/** A message of a chat, near the time a head names. */
ReplyNear message(const QString& author, qint64 timeMs, const QString& words, qint64 id = 0)
{
    ReplyNear made;
    made.row.localId = id;
    made.row.authorTail = keyTail(author);
    made.row.sentMs = timeMs;
    made.row.words = words;
    made.ours = author == me;
    made.authorKey = author;
    made.name = author == amina ? QStringLiteral("Amina")
                                : author == bilal ? QStringLiteral("Bilal") : QString();
    return made;
}

/** A photo, or another file, that came without a caption. */
ReplyNear photo(const QString& author, qint64 timeMs, const QString& fileName)
{
    ReplyNear made = message(author, timeMs, QString());
    made.file = true;
    made.fileName = fileName;
    return made;
}

ReplyMeta head(const QString& tail, const QString& name, const QString& words, qint64 timeMs = t0,
               qint64 id = 0)
{
    ReplyMeta meta;
    meta.localId = id;
    meta.authorKey = tail;
    meta.timeMs = timeMs;
    meta.authorName = name;
    meta.words = words;
    return meta;
}

QuotedAuthor person(const QString& name, const QString& key)
{
    return QuotedAuthor(Kind::Person, name, toneIndex(key));
}

QuotedAuthor us()
{
    return QuotedAuthor(Kind::Us, QString(), youTone);
}

/** Whom a head names in a chat of ours with Amina and Bilal, where rows stand near its time. */
QuotedAuthor named(const ReplyMeta& meta, const QVector<ReplyNear>& rows = {},
                   bool ourReply = false, int* reads = nullptr)
{
    ReplyChat chat;
    chat.isOurs = [](const QString& tail) { return tail == keyTail(me); };
    chat.personOf = [](const QString& tail) {
        return tail == keyTail(amina)
                   ? person(QStringLiteral("Amina"), amina)
                   : tail == keyTail(bilal) ? person(QStringLiteral("Bilal"), bilal)
                                            : QuotedAuthor();
    };
    chat.nearby = [&rows, reads] {
        if (reads) {
            ++*reads;
        }
        return rows;
    };
    return quotedAuthor(meta, chat, ourReply);
}

const QString ten = QStringLiteral("At ten");
} // namespace

namespace QTest {
template <>
char* toString(const QuotedAuthor& author)
{
    return qstrdup(qPrintable(QStringLiteral("kind %1, \"%2\", tone %3")
                                  .arg(static_cast<int>(author.kind))
                                  .arg(author.name)
                                  .arg(author.tone)));
}
} // namespace QTest

class TestAirReplyHeads : public QObject
{
    Q_OBJECT

private slots:
    void theWordsOfAnOlderVersionAreNobodysName();
    void theWordsForUsAreNobodysName();
    void theLabelsOfFilesAndAlbums();
    void whomADraftNamesWhenItGoesOut_data();
    void whomADraftNamesWhenItGoesOut();
    void theHeadOfNobodyOnTheWire();

    void aKeyOfSomebodyHereNamesThemAsThisDeviceDoes();
    void aKeyOfNobodyHereLeavesTheNameThatCame();
    void ourKeyAloneProvesNothing();
    void aMessageOfOursIsNamedByMoreThanItsTime();
    void aFileOfOursIsNamedByItsNameOrALabel();
    void aHeadOfNobodyNamesWhoeverAloneSaidItsWords();
    void whatIsPrivateOrUnconfirmedNamesNobody();
    void theMessagesAreReadOnlyWhenTheyCount();
    void aNameThatLooksLikeTheWordForUsIsTheLabelUnlessWeGaveIt();
    void theEndOfAKeyIsItsTailOrTheWholeOfIt();
};

void TestAirReplyHeads::theWordsOfAnOlderVersionAreNobodysName()
{
    const QStringList words = wordsIn(heads(), QStringLiteral("unknownWords"));
    QCOMPARE(words.size(), 4);
    for (const QString& word : words) {
        QVERIFY2(isUnknownWord(word), qPrintable(word));
        QVERIFY2(isUnknownWord(QStringLiteral(" ") + word.toUpper() + QLatin1Char('\n')),
                 qPrintable(word));
        QVERIFY2(!isUnknownWord(word + QStringLiteral(" 1")), qPrintable(word));
        QVERIFY2(!isUnknownWord(word + word), qPrintable(word));
        QCOMPARE(carriedName(word), QString());
    }
    QVERIFY(!isUnknownWord(QString()));
    QVERIFY(!isUnknownWord(QStringLiteral("Amina")));
}

void TestAirReplyHeads::theWordsForUsAreNobodysName()
{
    const QStringList words = wordsIn(heads(), QStringLiteral("selfWords"));
    QCOMPARE(words.size(), 4);
    for (const QString& word : words) {
        QVERIFY2(isSelfWord(word), qPrintable(word));
        QVERIFY2(isSelfWord(word.toUpper()), qPrintable(word));
        QVERIFY2(isSelfWord(word.left(1) + QChar(0x200B) + word.mid(1)), qPrintable(word));
        QCOMPARE(carriedName(word), QString());
    }
    QVERIFY(isSelfWord(QStringLiteral("Y0u")));
    for (const QString& name : {QStringLiteral("Youssef"), QStringLiteral("You and I"),
                                QString::fromUtf8("Выше"), QString()}) {
        QVERIFY2(!isSelfWord(name), qPrintable(name));
        QCOMPARE(carriedName(name), name);
    }
}

void TestAirReplyHeads::theLabelsOfFilesAndAlbums()
{
    const QJsonObject labels = heads().value(QStringLiteral("fileLabels")).toObject();
    const QStringList files = wordsIn(labels, QStringLiteral("files"));
    QCOMPARE(files.size(), 20);
    for (const QString& words : files) {
        QVERIFY2(isFileLabel(words), qPrintable(words));
        QVERIFY2(isFileLabel(QLatin1Char('\n') + words + QLatin1Char(' ')), qPrintable(words));
        QVERIFY2(!isAlbumLabel(words), qPrintable(words));
    }
    const QStringList albums = wordsIn(labels, QStringLiteral("albums"));
    QVERIFY(!albums.isEmpty());
    for (const QString& words : albums) {
        QVERIFY2(isAlbumLabel(words), qPrintable(words));
        QVERIFY2(!isFileLabel(words), qPrintable(words));
    }
    const QStringList others = wordsIn(labels, QStringLiteral("words"));
    QVERIFY(!others.isEmpty());
    for (const QString& words : others) {
        QVERIFY2(!isFileLabel(words), qPrintable(words));
        QVERIFY2(!isAlbumLabel(words), qPrintable(words));
    }
}

void TestAirReplyHeads::whomADraftNamesWhenItGoesOut_data()
{
    QTest::addColumn<QJsonObject>("one");
    const QJsonArray drafts = heads().value(QStringLiteral("drafts")).toArray();
    for (int i = 0; i < drafts.size(); ++i) {
        const QJsonObject one = drafts.at(i).toObject();
        QTest::newRow(qPrintable(QStringLiteral("%1. %2").arg(i + 1).arg(
            one.value(QStringLiteral("says")).toString())))
            << one;
    }
}

/** A draft of the phones; the desktop keeps the head of a message that waits for a person. */
void TestAirReplyHeads::whomADraftNamesWhenItGoesOut()
{
    QFETCH(QJsonObject, one);
    const auto tailOf = [](const QJsonObject& whom) {
        const QString author = whom.value(QStringLiteral("author")).toString();
        return author.isEmpty() ? QString()
                                : keyTail(author == QStringLiteral("me") ? me : amina);
    };
    const QJsonObject kept = one.value(QStringLiteral("kept")).toObject();
    const QJsonObject goesOut = one.value(QStringLiteral("goesOut")).toObject();
    const bool ours = kept.value(QStringLiteral("ours")).toBool();
    const ReplyMeta meta =
        head(tailOf(kept), kept.value(QStringLiteral("name")).toString(), ten, t0 + 5, 7);
    const ReplyMeta sent = sentHead(meta, ours);
    QCOMPARE(sent.authorKey, tailOf(goesOut));
    QCOMPARE(sent.authorName, goesOut.value(QStringLiteral("name")).toString());
    QCOMPARE(sent.localId, meta.localId);
    QCOMPARE(sent.timeMs, meta.timeMs);
    QCOMPARE(sent.words, meta.words);
    const QString over = one.value(QStringLiteral("over")).toString();
    QCOMPARE(ours ? QStringLiteral("you")
                  : sent.authorName.isEmpty() ? QStringLiteral("message") : QStringLiteral("name"),
             over);
}

void TestAirReplyHeads::theHeadOfNobodyOnTheWire()
{
    const QJsonArray wires = heads().value(QStringLiteral("wires")).toArray();
    QVERIFY(!wires.isEmpty());
    for (const QJsonValue& value : wires) {
        const QJsonObject wire = value.toObject();
        const QString text = wire.value(QStringLiteral("text")).toString();
        const ReplyMeta meta =
            head(wire.value(QStringLiteral("tail")).toString(),
                 wire.value(QStringLiteral("name")).toString(),
                 wire.value(QStringLiteral("words")).toString(),
                 static_cast<qint64>(wire.value(QStringLiteral("ms")).toDouble()),
                 static_cast<qint64>(wire.value(QStringLiteral("id")).toDouble()));
        QCOMPARE(replyHead(meta), text);
        ReplyMeta read;
        QVERIFY(readReplyHead(text + QStringLiteral("I agree"), &read));
        QCOMPARE(read.localId, meta.localId);
        QCOMPARE(read.authorKey, meta.authorKey);
        QCOMPARE(read.timeMs, meta.timeMs);
        QCOMPARE(read.authorName, meta.authorName);
        QCOMPARE(read.words, meta.words);
    }
}

void TestAirReplyHeads::aKeyOfSomebodyHereNamesThemAsThisDeviceDoes()
{
    for (const QString& name : {QStringLiteral("Amina"), QStringLiteral("Somebody Else"),
                                QStringLiteral("You"), QString()}) {
        QCOMPARE(named(head(keyTail(amina), name, ten)), person(QStringLiteral("Amina"), amina));
        QCOMPARE(named(head(keyTail(amina).toLower(), name, ten)),
                 person(QStringLiteral("Amina"), amina));
    }
    // A word of an older version next to a key: it may be of an author nobody confirmed.
    QCOMPARE(named(head(keyTail(amina), QStringLiteral("Unknown"), ten)), QuotedAuthor());
}

void TestAirReplyHeads::aKeyOfNobodyHereLeavesTheNameThatCame()
{
    QCOMPARE(named(head(keyTail(other), QStringLiteral(" Zaynab\n"), ten)),
             QuotedAuthor(Kind::Header, QStringLiteral("Zaynab")));
    QCOMPARE(named(head(QString(), QStringLiteral("Zaynab"), ten)),
             QuotedAuthor(Kind::Header, QStringLiteral("Zaynab")));
    for (const QString& name : {QString(), QStringLiteral("You"), QStringLiteral("Unknown")}) {
        QCOMPARE(named(head(keyTail(other), name, ten)), QuotedAuthor());
    }
    // A word for us alone is a name that came, though one that says nothing.
    QCOMPARE(named(head(QString(), QStringLiteral("You"), ten), {message(amina, t0, ten)}),
             QuotedAuthor());
}

void TestAirReplyHeads::ourKeyAloneProvesNothing()
{
    const ReplyMeta meta = head(keyTail(me), QStringLiteral("Amina"), ten);
    const QuotedAuthor came(Kind::Header, QStringLiteral("Amina"));
    QCOMPARE(named(meta), came);
    QCOMPARE(named(meta, {message(me, t0, QStringLiteral("Another thing"))}), came);
    QCOMPARE(named(meta, {message(amina, t0, ten)}), came);
    QCOMPARE(named(head(keyTail(me), QString(), ten)), QuotedAuthor());
    QCOMPARE(named(head(keyTail(me), QStringLiteral("You"), ten)), QuotedAuthor());
}

void TestAirReplyHeads::aMessageOfOursIsNamedByMoreThanItsTime()
{
    const QString name = QStringLiteral("Somebody Else");
    const QVector<ReplyNear> rows{message(me, t0 + 800, ten, 41)};
    QCOMPARE(named(head(keyTail(me), name, ten), rows), us());
    // By its id, in a reply of ours only: the one in another is of the device of its author.
    const ReplyMeta byId = head(keyTail(me), name, QStringLiteral("Edited since"), t0, 41);
    QCOMPARE(named(byId, rows, true), us());
    QCOMPARE(named(byId, rows, false), QuotedAuthor(Kind::Header, name));
    // No id names the message that has none.
    QCOMPARE(named(head(keyTail(me), name, QStringLiteral("Edited since")), {message(me, t0, ten)},
                   true),
             QuotedAuthor(Kind::Header, name));
    // The words of another at that time, whoever's key the head has.
    QCOMPARE(named(head(keyTail(me), name, ten), {message(amina, t0, ten)}),
             QuotedAuthor(Kind::Header, name));
}

void TestAirReplyHeads::aFileOfOursIsNamedByItsNameOrALabel()
{
    const QuotedAuthor nobody;
    ReplyNear picture = photo(me, t0, QStringLiteral("photo 1.png"));
    const auto quotes = [&picture](const QString& words) {
        return named(head(keyTail(me), QString(), words), {picture});
    };
    QCOMPARE(quotes(QStringLiteral("photo 1.png")), us());
    QCOMPARE(quotes(QStringLiteral("Photo")), us());
    QCOMPARE(quotes(QStringLiteral("I agree")), nobody);
    QCOMPARE(quotes(QStringLiteral("Album: 5 photos")), nobody);
    picture.ofAlbum = true;
    QCOMPARE(quotes(QStringLiteral("Album: 5 photos")), us());
    QCOMPARE(quotes(QStringLiteral("Album: 5 photos, I agree")), nobody);
    // Words are no file.
    QCOMPARE(named(head(keyTail(me), QString(), QStringLiteral("Photo")), {message(me, t0, ten)}),
             nobody);
}

void TestAirReplyHeads::aHeadOfNobodyNamesWhoeverAloneSaidItsWords()
{
    const ReplyMeta meta = head(QString(), QString(), ten);
    const QuotedAuthor unconfirmed(Kind::Unconfirmed);
    QCOMPARE(named(meta), unconfirmed);
    QCOMPARE(named(meta, {message(amina, t0, ten)}), person(QStringLiteral("Amina"), amina));
    QCOMPARE(named(meta, {message(me, t0, ten)}), us());
    QCOMPARE(named(meta, {message(amina, t0, QStringLiteral("At nine"))}), unconfirmed);
    // Said again by the same author, and by another.
    QCOMPARE(named(meta, {message(amina, t0, ten), message(amina.toLower(), t0 + 900, ten)}),
             person(QStringLiteral("Amina"), amina));
    QCOMPARE(named(meta, {message(amina, t0, ten), message(bilal, t0 + 900, ten)}), unconfirmed);
    QCOMPARE(named(meta, {message(amina, t0, ten), message(me, t0 + 900, ten)}), unconfirmed);
    // A name that leaves nothing once it is cleaned is none.
    QCOMPARE(named(head(QString(), QString(QChar(0x200B)), ten), {message(amina, t0, ten)}),
             person(QStringLiteral("Amina"), amina));
}

void TestAirReplyHeads::whatIsPrivateOrUnconfirmedNamesNobody()
{
    const ReplyMeta meta = head(QString(), QString(), ten);
    const QuotedAuthor unconfirmed(Kind::Unconfirmed);
    ReplyNear doubted = message(amina, t0, ten);
    doubted.confirmed = false;
    QCOMPARE(named(meta, {doubted}), unconfirmed);
    ReplyNear whispered = message(amina, t0, ten);
    whispered.toAll = false;
    QCOMPARE(named(meta, {whispered}), unconfirmed);
    // What one member told another is not said to all: it doubts nothing that was.
    whispered.row.sentMs = t0 + 900;
    whispered.authorKey = bilal;
    QCOMPARE(named(meta, {message(amina, t0, ten), whispered}),
             person(QStringLiteral("Amina"), amina));
    // What an unconfirmed author said to all does.
    doubted.row.sentMs = t0 + 900;
    doubted.authorKey = bilal;
    QCOMPARE(named(meta, {message(amina, t0, ten), doubted}), unconfirmed);

    ReplyNear ours = message(me, t0, ten);
    ours.confirmed = false;
    QCOMPARE(named(head(keyTail(me), QString(), ten), {ours}), QuotedAuthor());
    ours.confirmed = true;
    ours.toAll = false;
    QCOMPARE(named(head(keyTail(me), QString(), ten), {ours}), QuotedAuthor());
}

void TestAirReplyHeads::theMessagesAreReadOnlyWhenTheyCount()
{
    int reads = 0;
    const QVector<ReplyNear> rows{message(me, t0, ten)};
    named(head(keyTail(amina), QStringLiteral("Amina"), ten), rows, false, &reads);
    named(head(keyTail(other), QStringLiteral("Zaynab"), ten), rows, false, &reads);
    named(head(QString(), QStringLiteral("Zaynab"), ten), rows, false, &reads);
    named(head(keyTail(me), QStringLiteral("Unknown"), ten), rows, false, &reads);
    QCOMPARE(reads, 0);
    named(head(keyTail(me), QStringLiteral("Yusuf"), ten), rows, false, &reads);
    QCOMPARE(reads, 1);
    named(head(QString(), QString(), ten), rows, false, &reads);
    QCOMPARE(reads, 2);
}

void TestAirReplyHeads::aNameThatLooksLikeTheWordForUsIsTheLabelUnlessWeGaveIt()
{
    const QString label = Names::fallbackLabel(amina, Names::Role::Member);
    const QString you = QStringLiteral("You");
    QCOMPARE(quotedName(QStringLiteral("Amina"), QString(), amina, label),
             QStringLiteral("Amina"));
    QCOMPARE(quotedName(you, QString(), amina, label), label);
    QCOMPARE(quotedName(you, QStringLiteral("Sister"), amina, label), label);
    QCOMPARE(quotedName(you, you, amina, label), you);
    // Beside another of the same look the name carries a mark of its key.
    const QString marked = you + Names::keySuffix(amina);
    QCOMPARE(quotedName(marked, QString(), amina, label), label);
    QCOMPARE(quotedName(marked, you, amina, label), marked);
}

void TestAirReplyHeads::theEndOfAKeyIsItsTailOrTheWholeOfIt()
{
    QVERIFY(isEndOfKey(keyTail(amina), amina));
    QVERIFY(isEndOfKey(amina, amina));
    QVERIFY(isEndOfKey(amina.toLower(), amina));
    QVERIFY(!isEndOfKey(QString(), amina));
    QVERIFY(!isEndOfKey(keyTail(bilal), amina));
    QVERIFY(!isEndOfKey(amina.right(6), amina));
}

QTEST_GUILESS_MAIN(TestAirReplyHeads)
#include "airreplyheads_test.moc"
