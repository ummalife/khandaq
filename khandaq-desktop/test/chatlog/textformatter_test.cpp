/*
    Copyright © 2017-2019 by The qTox Project Contributors

    This file is part of qTox, a Qt-based graphical interface for Tox.

    qTox is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    qTox is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with qTox.  If not, see <http://www.gnu.org/licenses/>.
*/

#include "src/chatlog/textformatter.h"

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QRegularExpression>
#include <QString>
#include <QtTest/QtTest>

#include <ctime>
#include <functional>

#ifndef KHANDAQ_URL_END_VECTORS
#error "KHANDAQ_URL_END_VECTORS names tools/links/url_end_vectors.json (cmake/Testing.cmake)"
#endif

#define PAIR_FORMAT(input, output) {QStringLiteral(input), QStringLiteral(output)}

using StringPair = QPair<QString, QString>;

namespace {
#define MAKE_LINK(url) "<a href=\"" url "\">" url "</a>"
#define MAKE_WWW_LINK(url) "<a href=\"http://" url "\">" url "</a>"

const QVector<QPair<QString, QString>> URL_CASES {
    PAIR_FORMAT("https://github.com/qTox/qTox/issues/4233",
                MAKE_LINK("https://github.com/qTox/qTox/issues/4233")),
    PAIR_FORMAT("www.youtube.com", MAKE_WWW_LINK("www.youtube.com")),
    PAIR_FORMAT("https://url.com/some*url/some*more*url/",
                MAKE_LINK("https://url.com/some*url/some*more*url/")),
    PAIR_FORMAT("https://url.com/some_url/some_more_url/",
                MAKE_LINK("https://url.com/some_url/some_more_url/")),
    PAIR_FORMAT("https://url.com/some~url/some~more~url/",
                MAKE_LINK("https://url.com/some~url/some~more~url/")),
    // Test case from issue #4275
    PAIR_FORMAT("http://www.metacritic.com/game/pc/mass-effect-andromeda\n"
                "http://www.metacritic.com/game/playstation-4/mass-effect-andromeda\n"
                "http://www.metacritic.com/game/xbox-one/mass-effect-andromeda",
                MAKE_LINK("http://www.metacritic.com/game/pc/mass-effect-andromeda") "\n"
                MAKE_LINK("http://www.metacritic.com/game/playstation-4/mass-effect-andromeda") "\n"
                MAKE_LINK("http://www.metacritic.com/game/xbox-one/mass-effect-andromeda")),
    PAIR_FORMAT("http://site.com/part1/part2 "
                "http://site.com/part3 and one more time "
                "www.site.com/part1/part2",
                MAKE_LINK("http://site.com/part1/part2") " "
                MAKE_LINK("http://site.com/part3") " and one more time "
                MAKE_WWW_LINK("www.site.com/part1/part2")),
    PAIR_FORMAT("https://127.0.0.1/asd\n"
                "https://ABCD:EF01:2345:6789:ABCD:EF01:2345:6789/\n"
                "ftp://2001:DB8::8:800:200C:417A/\n"
                "http://::1/\n"
                "http://::/\n"
                "https://127.0.0.1:8080/asd "
                "https://[ABCD:EF01:2345:6789:ABCD:EF01:2345:6789]:8080/ "
                "ftp://[2001:DB8::8:800:200C:417A]:21/ "
                "http://[::1]:22/ "
                "http://[::]:20/ ",
                MAKE_LINK("https://127.0.0.1/asd") "\n"
                MAKE_LINK("https://ABCD:EF01:2345:6789:ABCD:EF01:2345:6789/") "\n"
                MAKE_LINK("ftp://2001:DB8::8:800:200C:417A/") "\n"
                MAKE_LINK("http://::1/") "\n"
                MAKE_LINK("http://::/") "\n"
                MAKE_LINK("https://127.0.0.1:8080/asd") " "
                MAKE_LINK("https://[ABCD:EF01:2345:6789:ABCD:EF01:2345:6789]:8080/") " "
                MAKE_LINK("ftp://[2001:DB8::8:800:200C:417A]:21/") " "
                MAKE_LINK("http://[::1]:22/") " "
                MAKE_LINK("http://[::]:20/") " "
                ),
    // Test case from issue #4853 (include unicode, ending brackets that are part of URL)
    PAIR_FORMAT("https://ja.wikipedia.org/wiki/印章",
                MAKE_LINK("https://ja.wikipedia.org/wiki/印章")),
    PAIR_FORMAT("https://en.wikipedia.org/wiki/Seal_(East_Asia)",
                MAKE_LINK("https://en.wikipedia.org/wiki/Seal_(East_Asia)")),
    // Test cases from issue #4295 (exclude surrounding quotes, brackets, ending punctuation)
    PAIR_FORMAT("(http://www.google.com)",
                "(" MAKE_LINK("http://www.google.com") ")"),
    PAIR_FORMAT("&quot;http://www.google.com&quot;",
                "&quot;" MAKE_LINK("http://www.google.com") "&quot;"),
    PAIR_FORMAT("http://www.google.com.",
                MAKE_LINK("http://www.google.com") "."),
    PAIR_FORMAT("http://www.google.com,",
                MAKE_LINK("http://www.google.com") ","),
    PAIR_FORMAT("http://www.google.com?",
                MAKE_LINK("http://www.google.com") "?"),
    PAIR_FORMAT("https://google.com?gfe_rd=cr",
                MAKE_LINK("https://google.com?gfe_rd=cr")),
    PAIR_FORMAT("[&quot;https://en.wikipedia.org/wiki/Seal_(East_Asia)&quot;]?",
                "[&quot;" MAKE_LINK("https://en.wikipedia.org/wiki/Seal_(East_Asia)") "&quot;]?")
};

#undef PAIR_FORMAT

using UrlHighlightFunction = QString(*)(const QString&);

/**
 * @brief Function for testing URL highlighting
 * @param data Test data - map of "URL - HTML-wrapped URL"
 */
void urlHighlightTest(UrlHighlightFunction function, const QVector<QPair<QString, QString>>& data)
{
    for (const QPair<QString, QString>& p : data) {
        QString result = function(p.first);
        QVERIFY(p.second == result);
    }
}

/** The HTML of `text` under `mode`, with its links and mentions `anchors`. */
QString htmlOf(const QString& text, Air::TextFormat::Mode mode,
               const QVector<TextFormatter::Anchor>& anchors = {},
               const std::function<QString(const QString&)>& pictures = {})
{
    QVector<Air::TextFormat::Range> links;
    QVector<Air::TextFormat::Range> mentions;
    for (const TextFormatter::Anchor& anchor : anchors) {
        (anchor.mention ? mentions : links).append({anchor.start, anchor.length});
    }
    return TextFormatter::wordsHtml(Air::TextFormat::shown(text, links, mentions, mode), anchors, pictures);
}
} // namespace

class TestTextFormatter : public QObject
{
    Q_OBJECT
private slots:
    void urlTest();
    void urlEndVectors();
    void anAddressEndsAtWhatTheBubbleDrawsAfterIt();
    void eachRunIsDrawnWholeInItsStyles();
    void hideTheMarksKeepsTheLinkWholeAndLeadingWhereItLed();
    void aLinkAndAMentionInsideStylesKeepTheirOwnInk();
    void quoteLinesWrapEverythingElse();
    void codeIsWrittenAsTypedAndTheRestTakesPictures();
    void theWordsAreEscapedAndOffDrawsThemAsTyped();
private:
    UrlHighlightFunction urlHighlightFunction = TextFormatter::highlightURI;
};

/**
 * KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 5): a span is one run, drawn whole: bold at weight 600, italic,
 * underline, strike, code in the class the bubble's rules dress (Text::bubbleRulesOf); a doubled span and a span
 * around another add up.
 */
void TestTextFormatter::eachRunIsDrawnWholeInItsStyles()
{
    using Mode = Air::TextFormat::Mode;
    QCOMPARE(htmlOf(QStringLiteral("say *hi*"), Mode::Keep),
             QStringLiteral("say <span style=\"font-weight:600\">*hi*</span>"));
    QCOMPARE(htmlOf(QStringLiteral("say *hi*"), Mode::Hide), QStringLiteral("say <span style=\"font-weight:600\">hi</span>"));
    QCOMPARE(htmlOf(QStringLiteral("/a/ _b_ ~c~ `d`"), Mode::Hide),
             QStringLiteral("<i>a</i> <u>b</u> <s>c</s> <span class=\"code\">d</span>"));
    QCOMPARE(htmlOf(QStringLiteral("*x /y/ z*"), Mode::Hide),
             QStringLiteral("<span style=\"font-weight:600\">x </span><span style=\"font-weight:600\"><i>y</i></span>"
                            "<span style=\"font-weight:600\"> z</span>"));
    QCOMPARE(htmlOf(QStringLiteral("**twice**"), Mode::Hide), QStringLiteral("<span style=\"font-weight:600\">twice</span>"));
    // A block's line breaks next to its fences go with them under Hide the marks (section 4).
    QCOMPARE(htmlOf(QStringLiteral("```\nint a;\n```"), Mode::Hide), QStringLiteral("<span class=\"code\">int a;</span>"));
}

/**
 * Hide the marks takes the marks out after the links are found on the words as typed (section 3.6): the anchor
 * holds the link whole and leads where it led; a mark inside a link is no mark.
 */
void TestTextFormatter::hideTheMarksKeepsTheLinkWholeAndLeadingWhereItLed()
{
    using Mode = Air::TextFormat::Mode;
    const QString text = QStringLiteral("*https://example.com/a_b_c* and _x_");
    const QVector<TextFormatter::Anchor> link{{1, 25, QStringLiteral("https://example.com/a_b_c"), false}};
    QCOMPARE(htmlOf(text, Mode::Hide, link),
             QStringLiteral("<a href=\"https://example.com/a_b_c\"><span style=\"font-weight:600\">"
                            "https://example.com/a_b_c</span></a> and <u>x</u>"));
    const QString www = QStringLiteral("_www.example.com_");
    QCOMPARE(htmlOf(www, Mode::Hide, {{1, 15, QStringLiteral("http://www.example.com"), false}}),
             QStringLiteral("<a href=\"http://www.example.com\"><u>www.example.com</u></a>"));
}

/** The anchor stands inside code and the quote line, so its own ink wins (Qt takes the innermost colour). */
void TestTextFormatter::aLinkAndAMentionInsideStylesKeepTheirOwnInk()
{
    using Mode = Air::TextFormat::Mode;
    QCOMPARE(htmlOf(QStringLiteral("`see https://example.com`"), Mode::Hide,
                    {{5, 19, QStringLiteral("https://example.com"), false}}),
             QStringLiteral("<span class=\"code\">see </span><span class=\"code\"><a href=\"https://example.com\">"
                            "https://example.com</a></span>"));
    QCOMPARE(htmlOf(QStringLiteral("hi *@Amina*"), Mode::Hide, {{4, 6, QStringLiteral("khandaq-mention:AB"), true}}),
             QStringLiteral("hi <a class=\"mention\" href=\"khandaq-mention:AB\"><span style=\"font-weight:600\">"
                            "@Amina</span></a>"));
    // A mark inside a mention pairs with nothing outside it (section 9, point 5 before X-6).
    QCOMPARE(htmlOf(QStringLiteral("*@Am*na"), Mode::Hide, {{1, 6, QStringLiteral("khandaq-mention:AB"), true}}),
             QStringLiteral("*<a class=\"mention\" href=\"khandaq-mention:AB\">@Am*na</a>"));
}

void TestTextFormatter::quoteLinesWrapEverythingElse()
{
    using Mode = Air::TextFormat::Mode;
    QCOMPARE(htmlOf(QStringLiteral("> a *b*\nc"), Mode::Hide),
             QStringLiteral("<span class=\"quote\">&gt; a </span><span class=\"quote\"><span style=\"font-weight:600\">b"
                            "</span></span>\nc"));
    // Off draws the quote lines too, with nothing else.
    QCOMPARE(htmlOf(QStringLiteral("> a *b*"), Mode::Off), QStringLiteral("<span class=\"quote\">&gt; a *b*</span>"));
    // A line of a code block is no quote line.
    QCOMPARE(htmlOf(QStringLiteral("```\n> x\n```"), Mode::Keep),
             QStringLiteral("<span class=\"code\">```\n&gt; x\n```</span>"));
}

void TestTextFormatter::codeIsWrittenAsTypedAndTheRestTakesPictures()
{
    using Mode = Air::TextFormat::Mode;
    const auto pictures = [](const QString& escaped) {
        return QString(escaped).replace(QStringLiteral(":)"), QStringLiteral("<img src=\"smile\"/>"));
    };
    QCOMPARE(htmlOf(QStringLiteral(":) `:)`"), Mode::Hide, {}, pictures),
             QStringLiteral("<img src=\"smile\"/> <span class=\"code\">:)</span>"));
}

void TestTextFormatter::theWordsAreEscapedAndOffDrawsThemAsTyped()
{
    using Mode = Air::TextFormat::Mode;
    QCOMPARE(htmlOf(QStringLiteral("<b>*\"x\"*</b> & y"), Mode::Off),
             QStringLiteral("&lt;b&gt;*&quot;x&quot;*&lt;/b&gt; &amp; y"));
    // A quotation mark opens a span and closes one (section 3.1); "<" bounds none, as a sign of maths.
    QCOMPARE(htmlOf(QStringLiteral("a \"*b*\" <*c*>"), Mode::Hide),
             QStringLiteral("a &quot;<span style=\"font-weight:600\">b</span>&quot; &lt;*c*&gt;"));
    QCOMPARE(htmlOf(QString(), Mode::Keep), QString());
}

void TestTextFormatter::urlTest()
{
    urlHighlightTest(urlHighlightFunction, URL_CASES);
}

namespace {
/** The words of the links in `html` and where each goes, as QString::toHtmlEscaped wrote the words. */
QVector<QPair<QString, QString>> linksOf(const QString& html)
{
    static const QRegularExpression anchor(QStringLiteral("<a href=\"([^\"]*)\">([^<]*)</a>"));
    auto unescaped = [](QString words) {
        words.replace(QLatin1String("&lt;"), QLatin1String("<"));
        words.replace(QLatin1String("&gt;"), QLatin1String(">"));
        words.replace(QLatin1String("&quot;"), QLatin1String("\""));
        return words.replace(QLatin1String("&amp;"), QLatin1String("&"));
    };
    QVector<QPair<QString, QString>> links;
    QRegularExpressionMatchIterator found = anchor.globalMatch(html);
    while (found.hasNext()) {
        const QRegularExpressionMatch match = found.next();
        links.append({unescaped(match.captured(2)), unescaped(match.captured(1))});
    }
    return links;
}
} // namespace

/**
 * KHANDAQ (MSG-17): where a web address in the words starts and ends, against every case of
 * tools/links/url_end_vectors.json (docs/LINKS.md section 16), as Android and iOS read them. The words go in as the
 * bubble has them, escaped (ChatMessage::createBody); a link opens its address, "http://" before "www." and "pic.".
 */
void TestTextFormatter::urlEndVectors()
{
    QFile file(QStringLiteral(KHANDAQ_URL_END_VECTORS));
    QVERIFY2(file.open(QIODevice::ReadOnly), KHANDAQ_URL_END_VECTORS);
    const QJsonObject vectors = QJsonDocument::fromJson(file.readAll()).object();
    const QJsonArray cases = vectors.value(QStringLiteral("cases")).toArray();
    QCOMPARE(cases.size(), 126);
    QStringList failures;
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QString text = one.value(QStringLiteral("text")).toString();
        QStringList expected;
        for (const QJsonValue& link : one.value(QStringLiteral("links")).toArray()) {
            expected.append(link.toString());
        }
        QStringList found;
        for (const auto& link : linksOf(TextFormatter::highlightURI(text.toHtmlEscaped()))) {
            found.append(link.first);
            const bool withoutScheme = link.first.startsWith(QLatin1String("www."))
                                       || link.first.startsWith(QLatin1String("pic."));
            if (link.second != (withoutScheme ? QStringLiteral("http://") : QString()) + link.first) {
                failures.append(one.value(QStringLiteral("id")).toString() + QStringLiteral(": opens ") + link.second);
            }
        }
        if (found != expected) {
            failures.append(one.value(QStringLiteral("id")).toString() + QStringLiteral(": ")
                            + expected.join(QLatin1Char(' ')) + QStringLiteral(" but ")
                            + found.join(QLatin1Char(' ')));
        }
    }
    QCOMPARE(failures, QStringList());
}

/**
 * What the bubble puts in the words before the links (ChatMessage::createBody), the picture of an emoji or the span
 * of a quoted line, is one character of the words, as the emoji is: it ends an address and an address starts after
 * it, and nothing inside the tag is read; an escaped character is the one it stands for.
 */
void TestTextFormatter::anAddressEndsAtWhatTheBubbleDrawsAfterIt()
{
    const QString picture = QStringLiteral("<img title=\"https://example.org/x :)\" src=\"x\"/>");
    const QVector<QPair<QString, QString>> page{
        {QStringLiteral("https://example.com/page"), QStringLiteral("https://example.com/page")}};
    QCOMPARE(linksOf(TextFormatter::highlightURI(QStringLiteral("look https://example.com/page") + picture
                                                 + QStringLiteral("!"))),
             page);
    QCOMPARE(linksOf(TextFormatter::highlightURI(picture + QStringLiteral("https://example.com/page"))), page);
    QCOMPARE(linksOf(TextFormatter::highlightURI(QStringLiteral("look") + picture)),
             (QVector<QPair<QString, QString>>{}));
    QCOMPARE(TextFormatter::highlightURI(QStringLiteral("<span class=quote>&gt; see https://example.com/a?b=1&amp;c=2. </span>")),
             QStringLiteral("<span class=quote>&gt; see <a href=\"https://example.com/a?b=1&amp;c=2\">"
                            "https://example.com/a?b=1&amp;c=2</a>. </span>"));
    QCOMPARE(TextFormatter::highlightURI(QStringLiteral("&quot;www.example.com&quot; and ftp://example.org/x.")),
             QStringLiteral("&quot;<a href=\"http://www.example.com\">www.example.com</a>&quot; and "
                            "<a href=\"ftp://example.org/x\">ftp://example.org/x</a>."));
}

QTEST_GUILESS_MAIN(TestTextFormatter)
#include "textformatter_test.moc"
