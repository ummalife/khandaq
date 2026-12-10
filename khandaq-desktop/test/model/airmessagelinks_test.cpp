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

// KHANDAQ (parity MSG-06): the links Copy Link takes from the words of a message, against every
// vector of tools/messages/message_links.json whose needs are the desktop's, read where the
// repository keeps it; and that they are the links the bubble makes of the words.

#include "src/chatlog/textformatter.h"
#include "src/model/air/airmessagelinks.h"

#include <QFile>
#include <QGuiApplication>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QTextCharFormat>
#include <QTextCursor>
#include <QTextDocument>
#include <QtTest/QtTest>

#include <algorithm>

#ifndef KHANDAQ_MESSAGE_LINKS
#error "KHANDAQ_MESSAGE_LINKS names tools/messages/message_links.json (cmake/Testing.cmake)"
#endif

using Air::MessageLink;

namespace {
/** What the bubbles of the desktop show beside the links every bubble shows (no Markdown). */
const QStringList ownNeeds{QStringLiteral("tox-id"), QStringLiteral("unicode")};

QStringList addressesOf(const QVector<MessageLink>& links)
{
    QStringList addresses;
    for (const MessageLink& link : links) {
        addresses.append(link.address);
    }
    return addresses;
}

QStringList stringsOf(const QJsonValue& value)
{
    QStringList strings;
    for (const QJsonValue& one : value.toArray()) {
        strings.append(one.toString());
    }
    return strings;
}
} // namespace

class TestAirMessageLinks : public QObject
{
    Q_OBJECT
private slots:
    void theLinksAreThoseOfEveryClient();
    void aLinkLeadsWhereTheBubbleLeads();
    void theWordsAreReadAsTheBubbleReadsThem();
    void aLinkPressedElsewhereIsNotOfTheWords();
    void onlyTheStartOfLongWordsIsSearched();
    void theLinkUnderThePointerIsTheOneCopied();
};

void TestAirMessageLinks::theLinksAreThoseOfEveryClient()
{
    QFile file(QStringLiteral(KHANDAQ_MESSAGE_LINKS));
    QVERIFY(file.open(QIODevice::ReadOnly));
    const QJsonArray cases =
        QJsonDocument::fromJson(file.readAll()).object().value(QStringLiteral("cases")).toArray();
    int checked = 0;
    for (const QJsonValue& value : cases) {
        const QJsonObject vector = value.toObject();
        const QByteArray id = vector.value(QStringLiteral("id")).toString().toUtf8();
        const QStringList needs = stringsOf(vector.value(QStringLiteral("needs")));
        if (std::any_of(needs.begin(), needs.end(),
                        [](const QString& need) { return !ownNeeds.contains(need); })) {
            continue;
        }
        ++checked;
        const QString words = vector.value(QStringLiteral("text")).toString();
        const QVector<MessageLink> links = Air::messageLinks(words);
        QVERIFY2(addressesOf(links) == stringsOf(vector.value(QStringLiteral("links"))),
                 (id + ": " + addressesOf(links).join(QLatin1Char(' ')).toUtf8()).constData());
        for (const MessageLink& link : links) {
            QVERIFY2(words.mid(link.start).contains(link.address), id.constData());
        }
        // The address pressed is told by where the bubble leads from it.
        QString pressed = vector.value(QStringLiteral("pressed")).toString();
        for (const MessageLink& link : links) {
            if (link.address == pressed) {
                pressed = link.target;
            }
        }
        const QString copied = Air::linkToCopy(links, pressed);
        QVERIFY2(copied == vector.value(QStringLiteral("copy")).toString(),
                 (id + ": " + copied.toUtf8()).constData());
    }
    QVERIFY2(checked >= 26, qPrintable(QString::number(checked)));
}

void TestAirMessageLinks::aLinkLeadsWhereTheBubbleLeads()
{
    // KHANDAQ (MSG-17): the quotation marks are the sentence's (docs/LINKS.md section 16), the "&lt" the address's.
    const QVector<MessageLink> links = Air::messageLinks(
        QStringLiteral("at www.example.com/?a=1&b=2 and \"https://example.org/?q=x&lt=1\""));
    QCOMPARE(links.size(), 2);
    QCOMPARE(links.at(0).start, 3);
    QCOMPARE(links.at(0).address, QStringLiteral("www.example.com/?a=1&b=2"));
    QCOMPARE(links.at(0).target, QStringLiteral("http://www.example.com/?a=1&b=2"));
    QCOMPARE(links.at(1).start, 33);
    QCOMPARE(links.at(1).address, QStringLiteral("https://example.org/?q=x&lt=1"));
    QCOMPARE(links.at(1).target, links.at(1).address);
    // The one pressed, as the words write it, though it leads elsewhere.
    QCOMPARE(Air::linkToCopy(links, links.at(1).target), links.at(1).address);
    QCOMPARE(Air::linkToCopy(links, links.at(0).target),
             QStringLiteral("www.example.com/?a=1&b=2"));
}

/** In quotation marks and after markup, where the bubble has escaped characters of its own. */
void TestAirMessageLinks::theWordsAreReadAsTheBubbleReadsThem()
{
    for (const QString& words :
         {QStringLiteral("He said \"https://example.com/x\" yesterday"),
          QStringLiteral("<b>bold</b> & https://example.com/x"),
          QStringLiteral("a < b > c https://example.com/x?y=<z>"),
          QStringLiteral("> quoted https://example.com/x\nand www.example.org"),
          QStringLiteral("gemini://example.org/x tox:ABC mailto:amina@example.com")}) {
        const QString html = TextFormatter::highlightURI(words.toHtmlEscaped());
        const QVector<MessageLink> links = Air::messageLinks(words);
        QCOMPARE(links.size(), html.count(QStringLiteral("<a href=")));
        for (const MessageLink& link : links) {
            QVERIFY2(words.mid(link.start, link.address.size()) == link.address, qPrintable(words));
            QVERIFY2(html.contains(QStringLiteral("\">%1</a>").arg(link.address.toHtmlEscaped())),
                     qPrintable(words));
        }
    }
}

void TestAirMessageLinks::aLinkPressedElsewhereIsNotOfTheWords()
{
    const QVector<MessageLink> links =
        Air::messageLinks(QStringLiteral("see https://example.com/x"));
    QVERIFY(Air::pressedLink(links, QStringLiteral("https://example.com/x")));
    QVERIFY(!Air::pressedLink(links, QStringLiteral("https://example.com/")));
    QVERIFY(!Air::pressedLink(links, QString()));
    QVERIFY(!Air::pressedLink(QVector<MessageLink>(), QStringLiteral("https://example.com/x")));
    QVERIFY(
        Air::linkToCopy(QVector<MessageLink>(), QStringLiteral("https://example.com/x")).isEmpty());
}

void TestAirMessageLinks::onlyTheStartOfLongWordsIsSearched()
{
    const QString link = QStringLiteral("https://example.com/x");
    const QString filler = QStringLiteral("word ").repeated(Air::maxLinkWords / 5);
    QCOMPARE(addressesOf(Air::messageLinks(link + QLatin1Char(' ') + filler + link)),
             QStringList{link});
    // One the limit falls in is not copied cut.
    const QString before = filler.left(Air::maxLinkWords - 10);
    QVERIFY(Air::messageLinks(before + QLatin1Char(' ') + link).isEmpty());
    QVERIFY(Air::messageLinks(QString(Air::maxLinkWords * 4, QLatin1Char('a'))).isEmpty());
}

/**
 * Markdown as the bubble shows it, words as they are written: the address under the pointer is the
 * one a press opens (Text::getLinkAt) and the one copied.
 */
void TestAirMessageLinks::theLinkUnderThePointerIsTheOneCopied()
{
    const QString inLabel = QStringLiteral("https://example.org/map");
    const QString glued = QStringLiteral("https://example.com/plan");
    const QString words = QStringLiteral("Read [the map at %1 first](%2)").arg(inLabel, glued);
    const QVector<MessageLink> links = Air::messageLinks(words);
    // The document of the bubble, as ChatMessage::createBody makes it.
    QTextDocument bubble;
    bubble.setHtml(TextFormatter::highlightURI(words.toHtmlEscaped()));
    QCOMPARE(bubble.toPlainText(), words);
    const auto pressed = [&bubble, &words](const QString& address) {
        QTextCursor cursor(&bubble);
        cursor.setPosition(words.indexOf(address) + 1);
        return cursor.charFormat().anchorHref();
    };
    QCOMPARE(pressed(inLabel), inLabel);
    QCOMPARE(Air::linkToCopy(links, pressed(inLabel)), inLabel);
    // KHANDAQ (MSG-17): after the bracket that follows the label it is a link of its own, as on the
    // phones (docs/LINKS.md section 16: an address starts after an opening bracket, and the bracket
    // it did not open is not its own): a press there opens it, and Copy Link copies it.
    QCOMPARE(pressed(glued), glued);
    QCOMPARE(Air::linkToCopy(links, pressed(glued)), glued);
    QCOMPARE(addressesOf(links), (QStringList{inLabel, glued}));
}

int main(int argc, char* argv[])
{
    // QTextDocument needs a platform for its fonts, not a screen: CI has no display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QGuiApplication app(argc, argv);
    TestAirMessageLinks test;
    return QTest::qExec(&test, argc, argv);
}

#include "airmessagelinks_test.moc"
