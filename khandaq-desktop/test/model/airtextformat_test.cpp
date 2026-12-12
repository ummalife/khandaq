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

#include "src/model/air/airtextformat.h"

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QtTest/QtTest>

#ifndef KHANDAQ_FORMAT_VECTORS
#error "KHANDAQ_FORMAT_VECTORS names tools/text-formatting/format_vectors.json (cmake/Testing.cmake)"
#endif

namespace TextFormat = Air::TextFormat;

namespace {
QJsonObject vectors()
{
    QFile file(QStringLiteral(KHANDAQ_FORMAT_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

const char* const styleNames[] = {"bold", "italic", "underline", "strike", "code"};

QString describe(const QString& text, const QStringList& styles, const QString& link, int mention, bool quote)
{
    QString line = QStringLiteral("[%1]%2").arg(text, styles.join(QLatin1Char(',')));
    if (!link.isNull()) {
        line += QStringLiteral(" L=") + link;
    }
    if (mention >= 0) {
        line += QStringLiteral(" M=") + QString::number(mention);
    }
    if (quote) {
        line += QStringLiteral(" Q");
    }
    return line;
}

int indexOf(const QVector<TextFormat::Range>& ranges, int unit)
{
    for (int number = 0; number < ranges.size(); ++number) {
        if (unit >= ranges.at(number).start && unit < ranges.at(number).start + ranges.at(number).length) {
            return number;
        }
    }
    return -1;
}

/** The runs a choice draws, joined as the vectors join them: by styles, link, mention and quote. */
QStringList runsOf(const TextFormat::Shown& shown, const QVector<TextFormat::Range>& links, const QStringList& hrefs,
                   const QVector<TextFormat::Range>& mentions)
{
    QStringList out;
    QString buffer;
    bool open = false;
    std::uint8_t styles = 0;
    int link = -1;
    int mention = -1;
    bool quote = false;
    auto flush = [&] {
        if (open && !buffer.isEmpty()) {
            QStringList names;
            for (int bit = 0; bit < 5; ++bit) {
                if (styles & (1 << bit)) {
                    names.append(QString::fromLatin1(styleNames[bit]));
                }
            }
            out.append(describe(buffer, names, link >= 0 ? hrefs.at(link) : QString(), mention, quote));
        }
        buffer.clear();
    };
    for (int unit = 0; unit < shown.text.size(); ++unit) {
        if (shown.hidden.at(unit)) {
            continue;
        }
        const int unitLink = indexOf(links, unit);
        const int unitMention = indexOf(mentions, unit);
        if (open
            && (styles != shown.styles.at(unit) || link != unitLink || mention != unitMention
                || quote != shown.quote.at(unit))) {
            flush();
        }
        open = true;
        styles = shown.styles.at(unit);
        link = unitLink;
        mention = unitMention;
        quote = shown.quote.at(unit);
        buffer.append(shown.text.at(unit));
    }
    flush();
    return out;
}

QStringList expectedRuns(const QJsonArray& runs)
{
    QStringList out;
    for (const QJsonValue& value : runs) {
        const QJsonObject run = value.toObject();
        QStringList styles;
        for (const QJsonValue& style : run.value(QStringLiteral("styles")).toArray()) {
            styles.append(style.toString());
        }
        const QJsonValue link = run.value(QStringLiteral("link"));
        const QJsonValue mention = run.value(QStringLiteral("mention"));
        out.append(describe(run.value(QStringLiteral("text")).toString(), styles,
                            link.isString() ? link.toString() : QString(), mention.isDouble() ? mention.toInt() : -1,
                            run.value(QStringLiteral("quote")).toBool()));
    }
    return out;
}
} // namespace

class TestAirTextFormat : public QObject
{
    Q_OBJECT
private slots:
    void everyFormatCaseDrawsTheRunsOfTheContract();
    void theLimitsOfTheWordsAndOfABlock();
    void theInkOfANameInAGroupAndInAChat();
    void theTablesOfSection31AreThoseOfTheVectors();
    void aMarkOutsideTheWordsIsNoMark();
};

/**
 * KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 8): every case of format_vectors.json under Off, Keep the marks and
 * Hide the marks, with its links and mentions, joined into runs as the vectors join them. The desktop's own
 * formatter differed in 66 of these checks (section 9 before X-6 reached it).
 */
void TestAirTextFormat::everyFormatCaseDrawsTheRunsOfTheContract()
{
    const QJsonArray cases =
        vectors().value(QStringLiteral("cases")).toObject().value(QStringLiteral("format")).toArray();
    QCOMPARE(cases.size(), 119);
    QStringList failures;
    int checks = 0;
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QString text = one.value(QStringLiteral("text")).toString();
        QVector<TextFormat::Range> links;
        QStringList hrefs;
        for (const QJsonValue& link : one.value(QStringLiteral("links")).toArray()) {
            const QJsonArray parts = link.toArray();
            links.append({parts.at(0).toInt(), parts.at(1).toInt() - parts.at(0).toInt()});
            hrefs.append(parts.at(2).toString());
        }
        QVector<TextFormat::Range> mentions;
        for (const QJsonValue& mention : one.value(QStringLiteral("mentions")).toArray()) {
            const QJsonArray parts = mention.toArray();
            mentions.append({parts.at(0).toInt(), parts.at(1).toInt() - parts.at(0).toInt()});
        }
        const QPair<QString, TextFormat::Mode> modes[] = {{QStringLiteral("off"), TextFormat::Mode::Off},
                                                          {QStringLiteral("keep"), TextFormat::Mode::Keep},
                                                          {QStringLiteral("hide"), TextFormat::Mode::Hide}};
        for (const auto& mode : modes) {
            ++checks;
            const QStringList expected = expectedRuns(one.value(mode.first).toArray());
            const QStringList drawn = runsOf(TextFormat::shown(text, links, mentions, mode.second), links, hrefs,
                                             mentions);
            if (drawn != expected) {
                failures.append(QStringLiteral("%1 %2: %3 but %4")
                                    .arg(one.value(QStringLiteral("name")).toString(), mode.first,
                                         expected.join(QLatin1Char(' ')), drawn.join(QLatin1Char(' '))));
            }
        }
    }
    QCOMPARE(checks, 357);
    QCOMPARE(failures, QStringList());
}

void TestAirTextFormat::theLimitsOfTheWordsAndOfABlock()
{
    const QJsonObject doc = vectors();
    const QJsonArray limits =
        doc.value(QStringLiteral("cases")).toObject().value(QStringLiteral("limits")).toArray();
    QCOMPARE(limits.size(), 5);
    for (const QJsonValue& value : limits) {
        const QJsonObject limit = value.toObject();
        const QString words =
            limit.value(QStringLiteral("unit")).toString().repeated(limit.value(QStringLiteral("times")).toInt());
        const QString text = limit.value(QStringLiteral("fenced")).toBool()
                                 ? QStringLiteral("```") + words + QStringLiteral("```")
                                 : words;
        const TextFormat::Shown shown = TextFormat::shown(text, {}, {}, TextFormat::Mode::Keep);
        const bool formatted =
            std::any_of(shown.styles.cbegin(), shown.styles.cend(), [](std::uint8_t style) { return style != 0; });
        QVERIFY2(formatted == limit.value(QStringLiteral("formatted")).toBool(),
                 qPrintable(limit.value(QStringLiteral("name")).toString()));
    }
    QCOMPARE(doc.value(QStringLiteral("blockMax")).toInt(), TextFormat::blockMax);
    QCOMPARE(doc.value(QStringLiteral("wordsMax")).toInt(), TextFormat::wordsMax);
}

void TestAirTextFormat::theInkOfANameInAGroupAndInAChat()
{
    const QJsonArray names =
        vectors().value(QStringLiteral("cases")).toObject().value(QStringLiteral("names")).toArray();
    QCOMPARE(names.size(), 14);
    for (const QJsonValue& value : names) {
        const QJsonObject name = value.toObject();
        const TextFormat::NameInk ink =
            TextFormat::nameInk(name.value(QStringLiteral("chat")).toString() == QStringLiteral("group"),
                                name.value(QStringLiteral("coloredNames")).toBool(true),
                                name.value(QStringLiteral("author")).toString() == QStringLiteral("nobody"));
        const QString word = ink == TextFormat::NameInk::Tone  ? QStringLiteral("tone")
                             : ink == TextFormat::NameInk::Ink ? QStringLiteral("ink")
                                                               : QStringLiteral("meta");
        QVERIFY2(word == name.value(QStringLiteral("ink")).toString(),
                 qPrintable(name.value(QStringLiteral("name")).toString()));
    }
}

void TestAirTextFormat::theTablesOfSection31AreThoseOfTheVectors()
{
    const QJsonObject doc = vectors();
    QStringList white;
    for (const uint scalar : TextFormat::whiteSpace()) {
        white.append(QStringLiteral("%1").arg(scalar, 4, 16, QLatin1Char('0')).toUpper());
    }
    QStringList expectedWhite;
    for (const QJsonValue& one : doc.value(QStringLiteral("whiteSpace")).toArray()) {
        expectedWhite.append(one.toString());
    }
    QCOMPARE(white, expectedWhite);
    const QJsonObject after = doc.value(QStringLiteral("after")).toObject();
    const QJsonArray emoji = after.value(QStringLiteral("emoji")).toArray();
    QCOMPARE(emoji.size(), TextFormat::emojiRanges().size());
    for (int index = 0; index < emoji.size(); ++index) {
        const QJsonArray range = emoji.at(index).toArray();
        QCOMPARE(range.at(0).toString().toUInt(nullptr, 16), TextFormat::emojiRanges().at(index).first);
        QCOMPARE(range.at(1).toString().toUInt(nullptr, 16), TextFormat::emojiRanges().at(index).second);
    }
    QString bases;
    for (const QJsonValue& one : after.value(QStringLiteral("keycapBases")).toArray()) {
        bases += one.toString();
    }
    QCOMPARE(bases, TextFormat::keycapBases());
    QStringList signs;
    for (const auto& mark : TextFormat::marks()) {
        signs.append(mark.first);
    }
    QStringList expectedSigns;
    for (const QJsonValue& one : doc.value(QStringLiteral("marks")).toArray()) {
        expectedSigns.append(one.toObject().value(QStringLiteral("sign")).toString());
    }
    QCOMPARE(signs, expectedSigns);
    QStringList quoteSigns;
    for (const QJsonValue& one : doc.value(QStringLiteral("quoteSigns")).toArray()) {
        quoteSigns.append(one.toString());
    }
    QCOMPARE(quoteSigns, (QStringList{QStringLiteral(">"), QString(QChar(0xFF1E))}));
}

/** A range past the words, or empty, marks nothing and breaks nothing. */
void TestAirTextFormat::aMarkOutsideTheWordsIsNoMark()
{
    const QString text = QStringLiteral("*a* b");
    const TextFormat::Shown shown =
        TextFormat::shown(text, {{3, 40}, {-1, 2}, {0, 0}}, {{10, 1}}, TextFormat::Mode::Hide);
    QCOMPARE(shown.drawn(), QStringLiteral("a b"));
    QCOMPARE(int(shown.styles.at(1)), int(TextFormat::Bold));
    QVERIFY(TextFormat::shown(QString(), {}, {}, TextFormat::Mode::Keep).drawn().isEmpty());
}

QTEST_GUILESS_MAIN(TestAirTextFormat)
#include "airtextformat_test.moc"
