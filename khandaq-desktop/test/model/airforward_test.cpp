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

// KHANDAQ (02.12.2026, inbox #113): a forwarded message: the cases the clients share, read where
// the repository keeps them (tools/forwards/forward_vectors.json, design/DESIGN.md "A forwarded
// message"): how a chat shows a text with a header (Air::showForward) and what a forward of a row
// writes (Air::writeForward), read back with this desktop's own reader; then the words it writes a
// header in. What the chat and the form give them is test_chatreplycaption's.

#include "src/model/air/airforward.h"
#include "src/model/air/airpreferences.h"
#include "src/model/names/namerules.h"

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QtTest/QtTest>

#ifndef KHANDAQ_FORWARD_VECTORS
#error "KHANDAQ_FORWARD_VECTORS names tools/forwards/forward_vectors.json (cmake/Testing.cmake)"
#endif

using namespace Air;

namespace {
QJsonObject vectors()
{
    QFile file(QStringLiteral(KHANDAQ_FORWARD_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

ForwardWhere whereOf(const QString& in)
{
    if (in == QLatin1String("saved")) {
        return ForwardWhere::Saved;
    }
    return in == QLatin1String("group") ? ForwardWhere::Group : ForwardWhere::Person;
}

/** The line as the contract writes it, in one string: "none", "said|name|group", "author|name", "label|kind", "you". */
QString expectedLine(const QJsonValue& line)
{
    if (line.isNull()) {
        return QStringLiteral("none");
    }
    const QJsonObject one = line.toObject();
    const QString shows = one.value(QStringLiteral("shows")).toString();
    if (shows == QLatin1String("said")) {
        return QStringLiteral("said|%1|%2")
            .arg(one.value(QStringLiteral("name")).toString(),
                 one.value(QStringLiteral("group")).toString());
    }
    if (shows == QLatin1String("author")) {
        return one.contains(QStringLiteral("label"))
                   ? QStringLiteral("label|") + one.value(QStringLiteral("label")).toString()
                   : QStringLiteral("author|") + one.value(QStringLiteral("name")).toString();
    }
    return shows;
}

/** The line of this port in the same string; the label of an author is a member's in a group, else a contact's. */
QString lineOf(const ForwardLine& line, ForwardWhere where)
{
    switch (line.kind) {
    case ForwardLine::Kind::None:
        return QStringLiteral("none");
    case ForwardLine::Kind::Said:
        return QStringLiteral("said|%1|%2").arg(line.name, line.group);
    case ForwardLine::Kind::Author:
        return QStringLiteral("author|") + line.name;
    case ForwardLine::Kind::AuthorLabel:
        // The chat fills the label in (ChatWidget::lookOf).
        return line.name.isEmpty()
                   ? QStringLiteral("label|%1")
                         .arg(where == ForwardWhere::Group ? QStringLiteral("member")
                                                           : QStringLiteral("contact"))
                   : QStringLiteral("label filled in: ") + line.name;
    case ForwardLine::Kind::You:
        return QStringLiteral("you");
    }
    return QString();
}

/**
 * What the contract says goes, as this desktop writes it in words (English unless told): the mark,
 * "Forwarded from" and the name isolated, or "Forwarded" for nobody, then the dot and the group
 * isolated; null for nothing.
 */
QString expectedText(const QJsonValue& goes, const QString& label,
                     const ForwardWords& words = englishForwardWords())
{
    if (goes.isNull()) {
        return QString();
    }
    const QJsonObject one = goes.toObject();
    const QString body = one.value(QStringLiteral("words")).toString();
    if (one.value(QStringLiteral("header")).isNull()) {
        return body;
    }
    const QJsonObject header = one.value(QStringLiteral("header")).toObject();
    const QString name = header.contains(QStringLiteral("label"))
                             ? label
                             : header.value(QStringLiteral("name")).toString();
    const QString group =
        header.contains(QStringLiteral("group"))
            ? forwardDot() + Names::isolate(header.value(QStringLiteral("group")).toString())
            : QString();
    const QString said = name.isEmpty() ? words.nobody + group
                                        : words.from.arg(Names::isolate(name) + group);
    return forwardMark() + said + QLatin1Char('\n') + body;
}

/** The row a write of the contract forwards, as this desktop keeps it. */
ForwardRow rowOf(const QJsonObject& one, const QJsonObject& keys)
{
    ForwardRow row;
    row.from = whereOf(one.value(QStringLiteral("from")).toString());
    const QString author = one.value(QStringLiteral("author")).toString();
    row.ours = author == QLatin1String("me");
    row.ownName = one.value(QStringLiteral("name")).toString();
    row.confirmed = one.value(QStringLiteral("confirmed")).toBool();
    row.authorLabel =
        Names::fallbackLabel(keys.value(author).toString(), row.from == ForwardWhere::Group
                                                                ? Names::Role::Member
                                                                : Names::Role::Contact);
    row.text = one.value(QStringLiteral("text")).toString();
    row.groupTitle = one.value(QStringLiteral("group")).toString();
    return row;
}

/** A header's words in a language every client reads, as this desktop's translations say them. */
ForwardWords wordsIn(const QString& language)
{
    ForwardWords words = englishForwardWords();
    if (language == QLatin1String("ru")) {
        words.from = QStringLiteral("Переслано от %1");
        words.nobody = QStringLiteral("Переслано");
    } else if (language == QLatin1String("ar")) {
        words.from = QStringLiteral("أُعيد توجيهها من %1");
        words.nobody = QStringLiteral("أُعيد توجيهها");
    } else if (language == QLatin1String("zh")) {
        words.from = QStringLiteral("转发自 %1");
        words.nobody = QStringLiteral("已转发");
    }
    return words;
}

/** Whom the header of goes names, as the contract says it; nobody for none. */
ForwardSaid expectedSaid(const QJsonValue& goes, const QString& label)
{
    ForwardSaid said;
    const QJsonObject header = goes.toObject().value(QStringLiteral("header")).toObject();
    said.name = header.contains(QStringLiteral("label"))
                    ? label
                    : header.value(QStringLiteral("name")).toString();
    said.group = header.value(QStringLiteral("group")).toString();
    return said;
}

QString describe(const ForwardSaid& said)
{
    return QStringLiteral("\"%1\" of \"%2\"").arg(said.name, said.group);
}
} // namespace

class TestAirForward : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void everyCaseOfTheReads();
    void everyCaseOfTheWrites();
    void theWordsOfTheContractAreTheOnesOfThisPort();
    void aHeaderIsWrittenInWordsEveryClientReads();
    void aWriterInAnotherLanguageWritesTheEnglishWords();
};

void TestAirForward::initTestCase()
{
    QVERIFY2(!vectors().value(QStringLiteral("reads")).toArray().isEmpty(),
             "tools/forwards/forward_vectors.json was not read: " KHANDAQ_FORWARD_VECTORS);
}

void TestAirForward::everyCaseOfTheReads()
{
    int cases = 0;
    for (const QJsonValue& value : vectors().value(QStringLiteral("reads")).toArray()) {
        const QJsonObject one = value.toObject();
        const QString text = one.value(QStringLiteral("text")).toString();
        const QString what = one.value(QStringLiteral("what")).toString() + QLatin1Char(' ') + text;
        const ForwardWhere where = whereOf(one.value(QStringLiteral("in")).toString());
        const QString name = one.value(QStringLiteral("name")).toString();
        const ForwardShown shown =
            showForward(where, one.value(QStringLiteral("author")).toString() == QLatin1String("me"),
                        one.value(QStringLiteral("confirmed")).toBool(), text,
                        [&name] { return name; });
        const QString words = shown.bodyStart > 0 ? text.mid(shown.bodyStart) : text;
        QVERIFY2(shown.ours == (one.value(QStringLiteral("side")).toString() == QLatin1String("end")),
                 qPrintable(what));
        QVERIFY2(words == one.value(QStringLiteral("words")).toString(),
                 qPrintable(what + QStringLiteral(": the words ") + words));
        const QString line = lineOf(shown.line, where);
        const QString expected = expectedLine(one.value(QStringLiteral("line")));
        QVERIFY2(line == expected,
                 qPrintable(what + QStringLiteral(": ") + line + QStringLiteral(", not ") + expected));
        ++cases;
    }
    QVERIFY(cases > 20);
}

void TestAirForward::everyCaseOfTheWrites()
{
    const QJsonObject all = vectors();
    const QJsonObject keys = all.value(QStringLiteral("keys")).toObject();
    int cases = 0;
    for (const QJsonValue& value : all.value(QStringLiteral("writes")).toArray()) {
        const QJsonObject one = value.toObject();
        const QString to = one.value(QStringLiteral("to")).toString();
        const ForwardRow row = rowOf(one, keys);
        const QString what = one.value(QStringLiteral("what")).toString() + QLatin1Char(' ')
                             + row.text + QStringLiteral(" to ") + to;
        const QJsonValue goes = one.value(QStringLiteral("goes"));
        const QString written = writeForward(row, to == QLatin1String("saved"), englishForwardWords());
        const QString expected = expectedText(goes, row.authorLabel);
        QVERIFY2(written == expected, qPrintable(what + QStringLiteral(": ") + written
                                                 + QStringLiteral(", not ") + expected));
        QVERIFY2(written.isNull() == goes.isNull(), qPrintable(what));
        // And this desktop reads what it wrote as the contract says.
        if (!goes.isNull() && !goes.toObject().value(QStringLiteral("header")).isNull()) {
            const ForwardHeaders back = forwardHeaders(written);
            QVERIFY2(!back.said.isEmpty(), qPrintable(what));
            QVERIFY2(back.said.first() == expectedSaid(goes, row.authorLabel),
                     qPrintable(what + QStringLiteral(": reads back as ")
                                + describe(back.said.first())));
            QVERIFY2(written.mid(back.bodyStart)
                         == goes.toObject().value(QStringLiteral("words")).toString(),
                     qPrintable(what));
        }
        ++cases;
    }
    QVERIFY(cases > 20);
}

void TestAirForward::theWordsOfTheContractAreTheOnesOfThisPort()
{
    const QJsonObject all = vectors();
    QCOMPARE(forwardMark(), all.value(QStringLiteral("mark")).toString());
    QCOMPARE(forwardDot(), all.value(QStringLiteral("dot")).toString());
    QCOMPARE(forwardHeaderMaxChars, all.value(QStringLiteral("headerMaxChars")).toInt());
    QCOMPARE(forwardMaxHeaders, all.value(QStringLiteral("maxHeaders")).toInt());
    // Every word for "Forwarded from" and for nobody reads as the contract says.
    for (const QJsonValue& from : all.value(QStringLiteral("from")).toArray()) {
        QVERIFY2(forwardSaidIn(from.toString() + QStringLiteral("Amina")).name == QLatin1String("Amina"),
                 qPrintable(from.toString()));
    }
    ForwardSaid nobodyInGroup;
    nobodyInGroup.group = QStringLiteral("Lessons");
    for (const QJsonValue& nobody : all.value(QStringLiteral("nobody")).toArray()) {
        QVERIFY2(forwardSaidIn(nobody.toString() + forwardDot() + QStringLiteral("Lessons"))
                     == nobodyInGroup,
                 qPrintable(nobody.toString()));
        QVERIFY2(forwardSaidIn(nobody.toString()) == ForwardSaid(), qPrintable(nobody.toString()));
    }
    for (const QJsonValue& unknown : all.value(QStringLiteral("unknownWords")).toArray()) {
        QVERIFY2(forwardSaidIn(unknown.toString()) == ForwardSaid(), qPrintable(unknown.toString()));
    }
    for (const QJsonValue& self : all.value(QStringLiteral("selfWords")).toArray()) {
        QVERIFY2(isForwardSelf(forwardSaidIn(self.toString()).name), qPrintable(self.toString()));
    }
    // The label of a key is nobody's own word for anybody.
    QVERIFY(isKeyLabel(Names::fallbackLabel(QStringLiteral("A1").repeated(32), Names::Role::Member)));
    QVERIFY(!isForwardSelf(QStringLiteral("You #A1B2C3")));
}

/**
 * A header goes in the words of this desktop when every client reads them as they mean them, as the
 * languages of the contract are; in English otherwise, so that a header written in another language
 * never reads as a name.
 */
void TestAirForward::aHeaderIsWrittenInWordsEveryClientReads()
{
    QCOMPARE(readableForwardWords(englishForwardWords(), QStringLiteral("en")).from,
             englishForwardWords().from);
    ForwardWords russian;
    russian.from = QStringLiteral("Переслано от %1");
    russian.nobody = QStringLiteral("Переслано");
    QCOMPARE(readableForwardWords(russian, QStringLiteral("ru")).from, russian.from);
    QCOMPARE(readableForwardWords(russian, QStringLiteral("ru")).nobody, russian.nobody);

    ForwardWords german;
    german.from = QStringLiteral("Weitergeleitet von %1");
    german.nobody = QStringLiteral("Weitergeleitet");
    ForwardWords noPlace;
    noPlace.from = QStringLiteral("Forwarded from");
    noPlace.nobody = QStringLiteral("Forwarded");
    ForwardWords namesSomebody;
    namesSomebody.from = englishForwardWords().from;
    namesSomebody.nobody = QStringLiteral("Amina");
    // Words of a language every client reads that do not read as meant (a translation gone wrong).
    for (const ForwardWords& words : {german, noPlace, namesSomebody, ForwardWords()}) {
        QCOMPARE(readableForwardWords(words, QStringLiteral("ru")).from,
                 englishForwardWords().from);
        QCOMPARE(readableForwardWords(words, QStringLiteral("ru")).nobody,
                 englishForwardWords().nobody);
    }

    // Nobody with the group, in Russian, reads as nobody with the group.
    ForwardRow unconfirmed;
    unconfirmed.from = ForwardWhere::Group;
    unconfirmed.confirmed = false;
    unconfirmed.ownName = QStringLiteral("Amina");
    unconfirmed.groupTitle = QStringLiteral("Lessons");
    unconfirmed.text = QStringLiteral("Salam");
    const QString written = writeForward(unconfirmed, true, russian);
    QCOMPARE(written, forwardMark() + russian.nobody + forwardDot()
                          + Names::isolate(QStringLiteral("Lessons")) + QStringLiteral("\nSalam"));
    ForwardSaid nobodyInGroup;
    nobodyInGroup.group = QStringLiteral("Lessons");
    QVERIFY(forwardHeaders(written).said.first() == nobodyInGroup);
}

/**
 * KHANDAQ (task 25, batch 0, decision 5 of docs/APP-LANGUAGES.md): the writes with a "language":
 * a writer whose interface speaks a language the clients out there do not read writes the line in
 * English ("wordsIn"), even when its own words would read as meant (a translation that took the
 * Russian ones stands for that here); a writer in en, ru, ar or zh writes its own. The desktop
 * names Chinese zh_CN.
 */
void TestAirForward::aWriterInAnotherLanguageWritesTheEnglishWords()
{
    const QJsonObject all = vectors();
    QStringList read;
    for (const QJsonValue& language : all.value(QStringLiteral("wireLanguages")).toArray()) {
        read.append(language.toString());
    }
    QCOMPARE(read, (QStringList{QStringLiteral("en"), QStringLiteral("ru"), QStringLiteral("ar"),
                                QStringLiteral("zh")}));
    const QJsonObject keys = all.value(QStringLiteral("keys")).toObject();
    int cases = 0;
    for (const QJsonValue& value : all.value(QStringLiteral("writes")).toArray()) {
        const QJsonObject one = value.toObject();
        if (!one.contains(QStringLiteral("language"))) {
            continue;
        }
        const QString language = one.value(QStringLiteral("language")).toString();
        const QString wire = one.value(QStringLiteral("wordsIn")).toString();
        const QString what = one.value(QStringLiteral("what")).toString();
        QVERIFY2(wireLanguage(language) == wire, qPrintable(what));
        const ForwardWords own = read.contains(language) ? wordsIn(language) : wordsIn("ru");
        const ForwardWords goes = readableForwardWords(own, language);
        QVERIFY2(goes.from == wordsIn(wire).from && goes.nobody == wordsIn(wire).nobody,
                 qPrintable(what + QStringLiteral(": ") + goes.from));
        const ForwardRow row = rowOf(one, keys);
        const QString to = one.value(QStringLiteral("to")).toString();
        const QString written = writeForward(row, to == QLatin1String("saved"), goes);
        const QString expected =
            expectedText(one.value(QStringLiteral("goes")), row.authorLabel, wordsIn(wire));
        QVERIFY2(written == expected, qPrintable(what + QStringLiteral(": ") + written
                                                 + QStringLiteral(", not ") + expected));
        // Every reader reads it back as meant.
        const ForwardHeaders back = forwardHeaders(written);
        QVERIFY2(!back.said.isEmpty(), qPrintable(what));
        ++cases;
    }
    QVERIFY(cases >= 12);
    QCOMPARE(wireLanguage(QStringLiteral("zh_CN")), QStringLiteral("zh"));
    QCOMPARE(readableForwardWords(wordsIn("zh"), QStringLiteral("zh_CN")).from, wordsIn("zh").from);
    QCOMPARE(readableForwardWords(wordsIn("ru"), QStringLiteral("uk")).from,
             englishForwardWords().from);
}

QTEST_GUILESS_MAIN(TestAirForward)
#include "airforward_test.moc"
