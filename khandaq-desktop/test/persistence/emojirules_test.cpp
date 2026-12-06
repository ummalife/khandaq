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

// KHANDAQ (task 27, docs/DESIGN-emoji.md): the port of tools/emoji/emoji_reference.py (EmojiRules) and
// its tables against every vector of tools/emoji/emoji_vectors.json, read where the repository keeps
// them; and the quick reactions of the menus (Air::quickReactions).

#include "src/model/air/airmessagemarks.h"
#include "src/persistence/emojirules.h"
#include "src/persistence/emojishown.h"

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QtTest/QtTest>

#ifndef KHANDAQ_EMOJI_VECTORS
#error "KHANDAQ_EMOJI_VECTORS names tools/emoji/emoji_vectors.json (cmake/Testing.cmake)"
#endif

namespace {
QStringList strings(const QJsonValue& array)
{
    QStringList out;
    for (const QJsonValue& value : array.toArray()) {
        out.append(value.toString());
    }
    return out;
}

QString kindName(EmojiRules::Kind kind)
{
    switch (kind) {
    case EmojiRules::Kind::Removed:
        return QStringLiteral("removed");
    case EmojiRules::Kind::Living:
        return QStringLiteral("living");
    case EmojiRules::Kind::Shown:
        break;
    }
    return QStringLiteral("shown");
}
} // namespace

class TestEmojiRules : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void theTablesAreTheRulesOfTheVectors();
    void units();
    void everyEmojiOfEveryClass();
    void drawnWithTheSettingOffAndOn();
    void typed();
    void theLineEmojiHidden();
    void offered();
    void theQuickReactionsOfTheMenus();
    void theSettingOfThisProfile();

private:
    QJsonObject vectors;
};

void TestEmojiRules::initTestCase()
{
    QFile file(QStringLiteral(KHANDAQ_EMOJI_VECTORS));
    if (!file.exists()) {
        // The Windows build exports khandaq-desktop alone (namerules_test).
        QSKIP("tools/emoji is not in this checkout");
    }
    QVERIFY2(file.open(QIODevice::ReadOnly), "was not read: " KHANDAQ_EMOJI_VECTORS);
    vectors = QJsonDocument::fromJson(file.readAll()).object();
    QVERIFY(!vectors.isEmpty());
}

void TestEmojiRules::theTablesAreTheRulesOfTheVectors()
{
    QCOMPARE(EmojiRules::rulesSha256(), vectors.value(QStringLiteral("rules_sha256")).toString());
}

void TestEmojiRules::units()
{
    int checked = 0;
    for (const QJsonValue& value : vectors.value(QStringLiteral("units")).toArray()) {
        const QJsonObject item = value.toObject();
        const QString text = item.value(QStringLiteral("text")).toString();
        QCOMPARE(EmojiRules::unitsOf(text), strings(item.value(QStringLiteral("units"))));
        ++checked;
    }
    QCOMPARE(checked, 20);
}

void TestEmojiRules::everyEmojiOfEveryClass()
{
    int checked = 0;
    const QJsonObject classes = vectors.value(QStringLiteral("classes")).toObject();
    for (auto kind = classes.constBegin(); kind != classes.constEnd(); ++kind) {
        for (const QString& item : strings(kind.value())) {
            QVERIFY2(EmojiRules::unitsOf(item).size() == 1, qPrintable(item));
            QVERIFY2(kindName(EmojiRules::classify(item)) == kind.key(), qPrintable(item));
            QVERIFY2(EmojiRules::offered(item, false) == (kind.key() != QLatin1String("removed")),
                     qPrintable(item));
            QVERIFY2(EmojiRules::offered(item, true) == (kind.key() == QLatin1String("shown")),
                     qPrintable(item));
            ++checked;
        }
    }
    QCOMPARE(checked, 4018);
}

void TestEmojiRules::drawnWithTheSettingOffAndOn()
{
    for (const QJsonValue& value : vectors.value(QStringLiteral("drawn")).toArray()) {
        const QJsonObject item = value.toObject();
        const QString text = item.value(QStringLiteral("text")).toString();
        QCOMPARE(EmojiRules::drawn(text, false), item.value(QStringLiteral("off")).toString());
        QCOMPARE(EmojiRules::drawn(text, true), item.value(QStringLiteral("on")).toString());
    }
}

void TestEmojiRules::typed()
{
    for (const QJsonValue& value : vectors.value(QStringLiteral("typed")).toArray()) {
        const QJsonObject item = value.toObject();
        QCOMPARE(EmojiRules::typed(item.value(QStringLiteral("text")).toString()),
                 item.value(QStringLiteral("typed")).toString());
    }
}

void TestEmojiRules::theLineEmojiHidden()
{
    for (const QJsonValue& value : vectors.value(QStringLiteral("hidden_note")).toArray()) {
        const QJsonObject item = value.toObject();
        const QString text = item.value(QStringLiteral("text")).toString();
        QCOMPARE(EmojiRules::hiddenNote(text, false), item.value(QStringLiteral("off")).toBool());
        QCOMPARE(EmojiRules::hiddenNote(text, true), item.value(QStringLiteral("on")).toBool());
    }
}

void TestEmojiRules::offered()
{
    for (const QJsonValue& value : vectors.value(QStringLiteral("offered")).toArray()) {
        const QJsonObject item = value.toObject();
        const QString text = item.value(QStringLiteral("item")).toString();
        QCOMPARE(EmojiRules::offered(text, false), item.value(QStringLiteral("off")).toBool());
        QCOMPARE(EmojiRules::offered(text, true), item.value(QStringLiteral("on")).toBool());
    }
}

void TestEmojiRules::theQuickReactionsOfTheMenus()
{
    const QJsonObject quick = vectors.value(QStringLiteral("quick_reactions")).toObject();
    QCOMPARE(EmojiRules::quickReactions(false), strings(quick.value(QStringLiteral("off"))));
    QCOMPARE(EmojiRules::quickReactions(true), strings(quick.value(QStringLiteral("on"))));
    QCOMPARE(Air::quickReactions(), strings(quick.value(QStringLiteral("off"))));
    QCOMPARE(Air::quickReactions(true), strings(quick.value(QStringLiteral("on"))));
}

/** What draws without Settings of its own follows the switch of the profile (EmojiShown). */
void TestEmojiRules::theSettingOfThisProfile()
{
    const bool before = EmojiShown::hidesLivingBeings();
    EmojiShown::setHidesLivingBeings(false);
    QVERIFY(EmojiShown::offered(QStringLiteral("😂")));
    QVERIFY(!EmojiShown::offered(QStringLiteral("🍺")));
    QCOMPARE(EmojiShown::drawn(QStringLiteral("Salam 😂 🍺 ok")), QStringLiteral("Salam 😂 ok"));
    EmojiShown::setHidesLivingBeings(true);
    QVERIFY(!EmojiShown::offered(QStringLiteral("😂")));
    QCOMPARE(EmojiShown::drawn(QStringLiteral("Salam 😂 🍺 ok")), QStringLiteral("Salam ok"));
    QVERIFY(EmojiShown::showsHiddenNote(QStringLiteral("😂")));
    EmojiShown::setHidesLivingBeings(before);
}

QTEST_GUILESS_MAIN(TestEmojiRules)
#include "emojirules_test.moc"
