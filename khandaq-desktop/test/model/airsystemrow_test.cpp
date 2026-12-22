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

#include "src/model/air/airsystemrow.h"

#include "src/core/toxpk.h"
#include "src/model/systemmessage.h"
#include "src/widget/air/airstrings.h"

#include <QTranslator>
#include <QtTest/QtTest>

#include <memory>

using namespace Air;

namespace {
const QChar open(isolateOpen);
const QChar close(isolateClose);

/** The key of a member, as toxcore gives it, of 32 times this byte. */
ToxPk keyOf(char byte)
{
    return ToxPk(QByteArray(ToxPk::size, byte));
}

const ToxPk bilal = keyOf('\x22');

SystemMessage row(SystemMessageType type, const SystemMessage::Args& args)
{
    SystemMessage message;
    message.messageType = type;
    message.timestamp = QDateTime(QDate(2026, 11, 30), QTime(17, 0));
    message.args = args;
    return message;
}

SystemRowArg nameArg(const QString& text, const ToxPk& key = bilal)
{
    SystemRowArg arg;
    arg.kind = SystemRowPart::Kind::Name;
    arg.text = text;
    arg.key = key.toString();
    return arg;
}

/** The words of the name at index as the row shows them: its marks around it. */
QString shownName(const SystemRow& filled, int index)
{
    const SystemRowName name = filled.names().at(index);
    return filled.text().mid(name.start, name.length);
}

/** The words a row of before showed in the current language: its pattern, its arguments in it. */
QString wordsOfBefore(const SystemMessage& message)
{
    return message.toString();
}
} // namespace

/**
 * KHANDAQ (30.11.2026, owner task 9): the words of a system row as parts, the name of a member where
 * the pattern of its language has it, isolated, with the member's key.
 */
class TestAirSystemRow : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void aNameStandsWhereItsPlaceholderIs();
    void twoNamesInARowHaveARangeEach();
    void aNameIsFoundByItsPlaceholderNotByItsWords();
    void eachLanguagePutsTheNameWhereItsPatternDoes_data();
    void eachLanguagePutsTheNameWhereItsPatternDoes();
    void markupAndControlsGoFromAName();
    void aHostileNameShowsCleanedOrTheLabelOfItsKey();
    void onlyARowThatNamesAMemberKeepsAKey();
    void aRowOfBeforeNamesItsMemberWithoutAKey();
    void aTitleAndAStatusAreIsolatedButAreNotNames();
    void rowsThatNameNobodyReadAsTheyDid();
    void aChangeOfAutoDeleteNamesThePersonAndThePeriod();
    void aRestoreSaysHowManyMessagesHadBeenAutoDeleted();
    void aChangeOfTheMemberListNamesWhoMadeIt();
};

void TestAirSystemRow::initTestCase()
{
    Q_INIT_RESOURCE(translations);
}

void TestAirSystemRow::aNameStandsWhereItsPlaceholderIs()
{
    const SystemRow filled =
        fillSystemRow(QStringLiteral("%1 has joined the group"), {nameArg(QStringLiteral("Amina"))});
    QCOMPARE(filled.parts.size(), 2);
    QVERIFY(filled.parts.at(0).kind == SystemRowPart::Kind::Name);
    QVERIFY(filled.parts.at(1).kind == SystemRowPart::Kind::Words);
    QCOMPARE(filled.text(),
             open + QStringLiteral("Amina") + close + QStringLiteral(" has joined the group"));
    QCOMPARE(filled.plainText(), QStringLiteral("Amina has joined the group"));
    const QVector<SystemRowName> names = filled.names();
    QCOMPARE(names.size(), 1);
    QCOMPARE(names.at(0).part, 0);
    QCOMPARE(names.at(0).start, 0);
    QCOMPARE(names.at(0).length, 7);
    QCOMPARE(names.at(0).name, QStringLiteral("Amina"));
    QCOMPARE(names.at(0).key, bilal.toString());
    // The one way a name goes in: plain, between the marks.
    QCOMPARE(systemRowName(QStringLiteral("Amina")), open + QStringLiteral("Amina") + close);

    // A placeholder without an argument stays as it is, and so do a lone % and %0.
    const SystemRow loose =
        fillSystemRow(QStringLiteral("100% of %1 and %2, %0"), {nameArg(QStringLiteral("Amina"))});
    QCOMPARE(loose.plainText(), QStringLiteral("100% of Amina and %2, %0"));
    QCOMPARE(loose.names().size(), 1);
    QCOMPARE(shownName(loose, 0), open + QStringLiteral("Amina") + close);
}

void TestAirSystemRow::twoNamesInARowHaveARangeEach()
{
    const SystemRow filled = systemRow(
        row(SystemMessageType::peerNameChanged,
            withMemberKey({QStringLiteral("Bilal"), QStringLiteral("Bilal Rahman")}, bilal)));
    QCOMPARE(filled.plainText(), QStringLiteral("Bilal is now known as Bilal Rahman"));
    const QVector<SystemRowName> names = filled.names();
    QCOMPARE(names.size(), 2);
    QCOMPARE(names.at(0).name, QStringLiteral("Bilal"));
    QCOMPARE(names.at(1).name, QStringLiteral("Bilal Rahman"));
    QCOMPARE(names.at(0).start, 0);
    QCOMPARE(names.at(0).length, 7);
    // After the first name with its marks and the words between.
    QCOMPARE(names.at(1).start, 7 + QStringLiteral(" is now known as ").size());
    QCOMPARE(names.at(1).length, 14);
    QCOMPARE(shownName(filled, 0), open + QStringLiteral("Bilal") + close);
    QCOMPARE(shownName(filled, 1), open + QStringLiteral("Bilal Rahman") + close);
    // Both are one member's: the name they had and the one they have.
    QCOMPARE(names.at(0).key, bilal.toString());
    QCOMPARE(names.at(1).key, bilal.toString());
}

void TestAirSystemRow::aNameIsFoundByItsPlaceholderNotByItsWords()
{
    // A name that is a word of the pattern: it is where %1 is, not where "joined" is.
    const SystemRow joined = systemRow(row(SystemMessageType::userJoinedGroup,
                                           withMemberKey({QStringLiteral("joined")}, bilal)));
    QCOMPARE(joined.plainText(), QStringLiteral("joined has joined the group"));
    QCOMPARE(joined.names().size(), 1);
    QCOMPARE(joined.names().at(0).start, 0);

    // KHANDAQ (names, 01.12.2026): of a %2 in a name the rules take the % and leave the digit
    // (docs/NAMES.md §5.1), and the second argument does not go into the first.
    const SystemRow renamed = systemRow(
        row(SystemMessageType::peerNameChanged,
            withMemberKey({QStringLiteral("%2 Bilal"), QStringLiteral("Rahman")}, bilal)));
    QCOMPARE(renamed.plainText(), QStringLiteral("2 Bilal is now known as Rahman"));
    QCOMPARE(shownName(renamed, 0), open + QStringLiteral("2 Bilal") + close);
    QCOMPARE(shownName(renamed, 1), open + QStringLiteral("Rahman") + close);
    // A %1 in a title stays in it: the arguments go in at once.
    const SystemRow titled = systemRow(
        row(SystemMessageType::titleChanged,
            withMemberKey({QStringLiteral("Amina"), QStringLiteral("%1 circle")}, bilal)));
    QCOMPARE(titled.plainText(), QStringLiteral("Amina renamed the group to %1 circle"));

    // Two members of one name: each range is its own placeholder's.
    const SystemRow same = systemRow(
        row(SystemMessageType::peerNameChanged,
            withMemberKey({QStringLiteral("Amina"), QStringLiteral("Amina")}, bilal)));
    QCOMPARE(same.names().size(), 2);
    QVERIFY(same.names().at(0).start != same.names().at(1).start);
}

void TestAirSystemRow::eachLanguagePutsTheNameWhereItsPatternDoes_data()
{
    QTest::addColumn<QString>("language");
    QTest::addColumn<QString>("joined");
    QTest::addColumn<QString>("label");
    QTest::newRow("en") << QString() << QStringLiteral("%1 has joined the group")
                        << QStringLiteral("Member #222222");
    QTest::newRow("ru") << QStringLiteral("ru") << QStringLiteral("%1 вошёл(а) в группу")
                        << QStringLiteral("Участник #222222");
    // Arabic says the verb first: the name stands after it, right to left.
    QTest::newRow("ar") << QStringLiteral("ar") << QStringLiteral("انضم %1 إلى المجموعة")
                        << QStringLiteral("عضو #222222");
    QTest::newRow("zh_CN") << QStringLiteral("zh_CN") << QStringLiteral("%1 加入了群组")
                           << QStringLiteral("成员 #222222");
}

void TestAirSystemRow::eachLanguagePutsTheNameWhereItsPatternDoes()
{
    QFETCH(QString, language);
    QFETCH(QString, joined);
    QFETCH(QString, label);
    std::unique_ptr<QTranslator> translator;
    if (!language.isEmpty()) {
        translator.reset(new QTranslator);
        QVERIFY2(translator->load(language, QStringLiteral(":translations/")), qPrintable(language));
        QCoreApplication::installTranslator(translator.get());
    }
    const QString amina = QStringLiteral("Amina");
    const QString arabic = QStringLiteral("أمينة");
    const SystemMessage join =
        row(SystemMessageType::userJoinedGroup, withMemberKey({amina}, bilal));
    QCOMPARE(join.pattern(), joined);
    const SystemRow joinRow = systemRow(join);
    QCOMPARE(joinRow.plainText(), joined.arg(amina));
    QCOMPARE(joinRow.names().size(), 1);
    QCOMPARE(joinRow.names().at(0).start, joined.indexOf(QStringLiteral("%1")));
    QCOMPARE(shownName(joinRow, 0), open + amina + close);
    // KHANDAQ (names, 01.12.2026): a member with no name is the label of their key in the language
    // of the row, as on the phones; a label kept in English too (the history keeps what it showed).
    for (const QString& nobody :
         {QString(), QStringLiteral("Peer 7"), QStringLiteral("Member #222222")}) {
        const SystemRow unnamed =
            systemRow(row(SystemMessageType::userJoinedGroup, withMemberKey({nobody}, bilal)));
        QVERIFY2(unnamed.plainText() == joined.arg(label),
                 qPrintable(language + QLatin1Char(' ') + unnamed.plainText()));
        QCOMPARE(unnamed.names().at(0).name, label);
    }

    // Every row that names a member, with a Latin and an Arabic name: its words are what the row
    // of before said, and each name is where its placeholder was.
    const QVector<SystemMessage> rows = {
        row(SystemMessageType::userJoinedGroup, withMemberKey({arabic}, bilal)),
        row(SystemMessageType::userLeftGroup, withMemberKey({amina}, bilal)),
        row(SystemMessageType::peerNameChanged, withMemberKey({amina, arabic}, bilal)),
        row(SystemMessageType::titleChanged,
            withMemberKey({arabic, QStringLiteral("Reading circle")}, bilal)),
        row(SystemMessageType::peerStateChange,
            withMemberKey({amina, QStringLiteral("online")}, bilal)),
    };
    for (const SystemMessage& message : rows) {
        const SystemRow filled = systemRow(message);
        const QString where = language + QLatin1Char(' ') + filled.plainText();
        QCOMPARE(filled.plainText(), wordsOfBefore(message));
        const bool twoNames = message.messageType == SystemMessageType::peerNameChanged;
        QCOMPARE(filled.names().size(), twoNames ? 2 : 1);
        QStringList shown;
        for (int i = 0; i < filled.names().size(); ++i) {
            const SystemRowName name = filled.names().at(i);
            QVERIFY2(shownName(filled, i) == open + name.name + close, qPrintable(where));
            QCOMPARE(name.key, bilal.toString());
            shown.append(name.name);
        }
        QStringList given{message.args[0]};
        if (twoNames) {
            given.append(message.args[1]);
        }
        shown.sort();
        given.sort();
        QCOMPARE(shown, given);
        // The name of %1 is where %1 stands in the pattern of the language, when no argument
        // comes before it.
        const QString pattern = message.pattern();
        const int first = pattern.indexOf(QStringLiteral("%1"));
        const int second = pattern.indexOf(QStringLiteral("%2"));
        QVERIFY2(first >= 0, qPrintable(where));
        if (second < 0 || first < second) {
            QCOMPARE(filled.names().at(0).start, first);
            QCOMPARE(filled.names().at(0).name, message.args[0]);
        }
    }
    if (translator) {
        QCoreApplication::removeTranslator(translator.get());
    }
}

/**
 * KHANDAQ (names, 01.12.2026): a name in a row is the name the rules leave of it (docs/NAMES.md
 * §5.1): the letters of tags stay words, their marks go, and so do the controls.
 */
void TestAirSystemRow::markupAndControlsGoFromAName()
{
    const QVector<QPair<QString, QString>> tagged{
        {QStringLiteral("<b>Bilal</b>"), QStringLiteral("b Bilal b")},
        {QStringLiteral("<script>alert(1)</script>"), QStringLiteral("script alert 1 script")}};
    for (const auto& name : tagged) {
        const SystemRow filled =
            systemRow(row(SystemMessageType::userJoinedGroup, withMemberKey({name.first}, bilal)));
        QCOMPARE(filled.plainText(), name.second + QStringLiteral(" has joined the group"));
        QCOMPARE(filled.text(),
                 open + name.second + close + QStringLiteral(" has joined the group"));
        QCOMPARE(filled.names().at(0).name, name.second);
        QCOMPARE(filled.names().at(0).length, name.second.size() + 2);
        // Nothing of it is markup, and nothing was escaped.
        QVERIFY(!filled.text().contains(QLatin1Char('<')));
        QVERIFY(!filled.text().contains(QStringLiteral("&lt;")));
    }

    // The controls of direction go (docs/NAMES.md §8): an override, and marks that would close the
    // isolate of the name, or open another one.
    const QChar override(0x202E);
    for (const QString& name :
         {override + QStringLiteral("Bilal"), QStringLiteral("Bilal") + close + override,
          QChar(0x2066) + QStringLiteral("Bil") + QChar(0x200F) + QStringLiteral("al")
              + QChar(0x061C) + QChar(0x2069)}) {
        const SystemRow filled =
            systemRow(row(SystemMessageType::userLeftGroup, withMemberKey({name}, bilal)));
        QCOMPARE(filled.text(),
                 open + QStringLiteral("Bilal") + close + QStringLiteral(" has left the group"));
        QCOMPARE(filled.plainText(), QStringLiteral("Bilal has left the group"));
        QCOMPARE(filled.names().at(0).name, QStringLiteral("Bilal"));
    }
    // A name stays on one line: a line break or a tab is a space, spaces one; controls go.
    QCOMPARE(systemRowNameText(QStringLiteral("Bi\nlal\r\nRahman\tX") + QChar(0x2028)
                               + QStringLiteral("Y")),
             QStringLiteral("Bi lal Rahman X Y"));
    QCOMPARE(systemRowNameText(QStringLiteral("Bi") + QChar(0x0007) + QChar(0x0000) + QChar(0x009B)
                               + QStringLiteral("lal")),
             QStringLiteral("Bilal"));
    // The letters of a name stay, a joiner between them goes, as the rules have it.
    const QString persian = QStringLiteral("می") + QChar(0x200C) + QStringLiteral("خواهم");
    QCOMPARE(systemRowNameText(persian), QStringLiteral("میخواهم"));
    QCOMPARE(systemRowName(QStringLiteral("Amina")), open + QStringLiteral("Amina") + close);

    // The name of the owner's audit (docs/NAMES.md, task 8): its % and the marks of its tags go,
    // the override goes, and the second name does not go into the first.
    const QString eve = QStringLiteral("Eve%1<b>x</b>") + override;
    const SystemRow renamed = systemRow(
        row(SystemMessageType::peerNameChanged, withMemberKey({eve, QStringLiteral("Y")}, bilal)));
    QCOMPARE(renamed.plainText(), QStringLiteral("Eve 1 b x b is now known as Y"));
    QCOMPARE(renamed.text(), open + QStringLiteral("Eve 1 b x b") + close
                                 + QStringLiteral(" is now known as ") + open + QStringLiteral("Y")
                                 + close);
    QCOMPARE(renamed.names().size(), 2);
    QCOMPARE(renamed.names().at(0).name, QStringLiteral("Eve 1 b x b"));
    QCOMPARE(renamed.names().at(1).name, QStringLiteral("Y"));
    // The words of before put both in at once too.
    QCOMPARE(row(SystemMessageType::peerNameChanged, {QStringLiteral("Eve%1"), QStringLiteral("Y")})
                 .toString(),
             QStringLiteral("Eve%1 is now known as Y"));
}

/**
 * KHANDAQ (names, 01.12.2026, owner task 8): a system row shows the name of a member as the rules
 * clean it, whatever bytes the row kept (docs/NAMES.md §5.1); a name that cleans to nothing, or to
 * the placeholder of a client, as the fallback label of the key the row keeps (§5.2), "Member" in a
 * group and "Contact" in a conversation; a name kept with the end of its key beside another member
 * of its name, with it (§5.5). Every name is isolated once (§6.2). A row of before, which keeps no
 * key, shows its name cleaned and no label.
 */
void TestAirSystemRow::aHostileNameShowsCleanedOrTheLabelOfItsKey()
{
    const QString label = QStringLiteral("Member #222222");
    // Bidi overrides, a zero width space, a tag, a line break, a digit and a zero byte.
    const QString hostile = QStringLiteral("Ad") + QChar(0x200B) + QStringLiteral("min")
                            + QChar(0x202E) + QStringLiteral("<img src=x>\n2")
                            + QChar(0x0000) + QStringLiteral("Bilal");
    const SystemRow joined =
        systemRow(row(SystemMessageType::userJoinedGroup, withMemberKey({hostile}, bilal)));
    QCOMPARE(joined.names().at(0).name, QStringLiteral("Admin img src x 2Bilal"));
    QCOMPARE(joined.text(), open + QStringLiteral("Admin img src x 2Bilal") + close
                                + QStringLiteral(" has joined the group"));
    QCOMPARE(joined.names().at(0).key, bilal.toString());

    // Nothing left of it: the label of the key, isolated once.
    for (const QString& nothing :
         {QString(), QStringLiteral("  "),
          QChar(0x202E) + QString(QChar(0x200B)) + QStringLiteral("123"), QStringLiteral("Khandaq"),
          QStringLiteral("<>"), QStringLiteral("Peer 7"), QStringLiteral("-1")}) {
        const SystemRow left =
            systemRow(row(SystemMessageType::userLeftGroup, withMemberKey({nothing}, bilal)));
        QCOMPARE(left.names().at(0).name, label);
        QCOMPARE(left.text(), open + label + close + QStringLiteral(" has left the group"));
        QCOMPARE(left.text().count(open), 1);
    }
    // The label a row shows again stays as it was, and so does the end of the key it was kept with.
    QCOMPARE(systemRowNameText(label, bilal.toString()), label);
    QCOMPARE(systemRowNameText(QStringLiteral("Amina #222222"), bilal.toString()),
             QStringLiteral("Amina #222222"));
    // Both names of a rename are the member's: each cleaned on its own.
    const SystemRow renamed = systemRow(row(
        SystemMessageType::peerNameChanged,
        withMemberKey({QChar(0x202E) + QStringLiteral("Bilal"), QStringLiteral("\n")}, bilal)));
    QCOMPARE(renamed.plainText(), QStringLiteral("Bilal is now known as ") + label);

    // A contact in a conversation.
    const SystemMessage::Args nameless = withMemberKey({QString(), QStringLiteral("online")}, bilal);
    const SystemRow status = systemRow(row(SystemMessageType::peerStateChange, nameless));
    QCOMPARE(status.names().at(0).name, QStringLiteral("Contact #222222"));

    // A row of before: its name cleaned, and no label of a key it does not have.
    QCOMPARE(systemRow(row(SystemMessageType::userJoinedGroup, {hostile})).names().at(0).name,
             QStringLiteral("Admin img src x 2Bilal"));
    QCOMPARE(systemRow(row(SystemMessageType::userJoinedGroup, {QStringLiteral("123")}))
                 .names()
                 .at(0)
                 .name,
             QString());
    // The stand-in objcTox writes for a member it has no name for is no name there either.
    QCOMPARE(systemRowNameText(QStringLiteral("Peer 4")), QString());
}

void TestAirSystemRow::onlyARowThatNamesAMemberKeepsAKey()
{
    const SystemMessage::Args kept = withMemberKey({QStringLiteral("Bilal")}, bilal);
    QCOMPARE(kept[0], QStringLiteral("Bilal"));
    QCOMPARE(kept[memberKeyArg], bilal.toString());
    QCOMPARE(withMemberKey({QStringLiteral("Bilal")}, ToxPk())[memberKeyArg], QString());

    // Upper case as ToxPk writes it; a key in lower case is the same key.
    SystemMessage lower = row(SystemMessageType::userJoinedGroup, kept);
    lower.args[memberKeyArg] = bilal.toString().toLower();
    QCOMPARE(systemRowKey(lower), bilal.toString());
    // Anything that is not a key is none.
    for (const QString& wrong : {QStringLiteral("air:unanswered"), QStringLiteral("22"),
                                 bilal.toString() + QStringLiteral("00"),
                                 bilal.toString().replace(0, 1, QLatin1Char('G'))}) {
        lower.args[memberKeyArg] = wrong;
        QCOMPARE(systemRowKey(lower), QString());
        QCOMPARE(systemRow(lower).names().at(0).key, QString());
    }

    // A call keeps whether it was answered there, and names nobody.
    for (const SystemMessageType type :
         {SystemMessageType::incomingCall, SystemMessageType::outgoingCall,
          SystemMessageType::callEnd, SystemMessageType::unexpectedCallEnd,
          SystemMessageType::fileSendFailed}) {
        const SystemMessage call = row(type, withMemberKey({QStringLiteral("Bilal")}, bilal));
        QVERIFY(!namesMember(type));
        QCOMPARE(systemRowKey(call), QString());
        QVERIFY(systemRow(call).names().isEmpty());
    }
    for (const SystemMessageType type :
         {SystemMessageType::userJoinedGroup, SystemMessageType::userLeftGroup,
          SystemMessageType::peerNameChanged, SystemMessageType::titleChanged,
          SystemMessageType::peerStateChange}) {
        QVERIFY(namesMember(type));
    }
}

void TestAirSystemRow::aRowOfBeforeNamesItsMemberWithoutAKey()
{
    // As the history keeps a row written before the keys: its last argument is empty.
    const SystemMessage before = row(SystemMessageType::userJoinedGroup, {QStringLiteral("Bilal")});
    QCOMPARE(systemRowKey(before), QString());
    const SystemRow filled = systemRow(before);
    QCOMPARE(filled.plainText(), QStringLiteral("Bilal has joined the group"));
    QCOMPARE(filled.names().size(), 1);
    QCOMPARE(filled.names().at(0).key, QString());
}

void TestAirSystemRow::aTitleAndAStatusAreIsolatedButAreNotNames()
{
    // A title is made safe as a name is, and isolated, but opens nothing.
    const QString title = QChar(0x202E) + QStringLiteral("Reading\ncircle");
    const SystemRow renamed = systemRow(row(
        SystemMessageType::titleChanged, withMemberKey({QStringLiteral("Amina"), title}, bilal)));
    QCOMPARE(renamed.names().size(), 1);
    QCOMPARE(renamed.names().at(0).name, QStringLiteral("Amina"));
    QCOMPARE(renamed.parts.size(), 3);
    QVERIFY(renamed.parts.at(2).kind == SystemRowPart::Kind::Value);
    QCOMPARE(renamed.parts.at(2).text, open + QStringLiteral("Reading circle") + close);
    QCOMPARE(renamed.parts.at(2).key, QString());
    QCOMPARE(renamed.plainText(), QStringLiteral("Amina renamed the group to Reading circle"));

    const SystemRow status = systemRow(row(SystemMessageType::peerStateChange,
                                           withMemberKey({QStringLiteral("Bilal"),
                                                          QStringLiteral("online")},
                                                         bilal)));
    QCOMPARE(status.plainText(), QStringLiteral("Bilal is now online"));
    QCOMPARE(status.names().size(), 1);
    QCOMPARE(status.names().at(0).key, bilal.toString());
}

void TestAirSystemRow::rowsThatNameNobodyReadAsTheyDid()
{
    const QVector<SystemMessage> rows = {
        row(SystemMessageType::fileSendFailed, {QStringLiteral("notes %1.txt")}),
        row(SystemMessageType::cleared, {}),
        row(SystemMessageType::callEnd, {QStringLiteral("Bilal"), QStringLiteral("4:12")}),
        row(SystemMessageType::unexpectedCallEnd, {QStringLiteral("Bilal"), QStringLiteral("0:12")}),
        row(SystemMessageType::outgoingCall, {QStringLiteral("Bilal")}),
        row(SystemMessageType::incomingCall, {QStringLiteral("Bilal")}),
        row(SystemMessageType::messageSendFailed, {}),
        row(SystemMessageType::selfJoinedGroup, {}),
        row(SystemMessageType::selfLeftGroup, {}),
    };
    for (const SystemMessage& message : rows) {
        const SystemRow filled = systemRow(message);
        QCOMPARE(filled.plainText(), wordsOfBefore(message));
        QVERIFY(filled.names().isEmpty());
        // Plain words, nothing to open; the name of a file is isolated as a title is.
        if (message.messageType != SystemMessageType::fileSendFailed) {
            QCOMPARE(filled.text(), filled.plainText());
        }
    }
    // The name of a file keeps its %1, as the row of before kept it.
    const SystemRow file = systemRow(rows.at(0));
    QCOMPARE(file.plainText(), QStringLiteral("Failed to send file \"notes %1.txt\""));
    QCOMPARE(file.text(), QStringLiteral("Failed to send file \"") + open
                              + QStringLiteral("notes %1.txt") + close + QStringLiteral("\""));
}

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 5.1, rule 8): the service line of a change of
 * auto-delete: ours names the period, theirs the person (a contact, isolated, with their key) and
 * the period, which is named in the language of the moment it shows.
 */
void TestAirSystemRow::aChangeOfAutoDeleteNamesThePersonAndThePeriod()
{
    // English takes its plural forms from en.ts, as the app does with English chosen.
    QTranslator english;
    QVERIFY(english.load(QStringLiteral("en"), QStringLiteral(":translations/")));
    QCoreApplication::installTranslator(&english);
    const QString week = QString::number(7 * 24 * 3600);
    const SystemRow ours = systemRow(
        row(SystemMessageType::autoDeleteChanged, withMemberKey({QStringLiteral("ourSet"), week, QStringLiteral("Bilal")}, bilal)));
    QCOMPARE(ours.plainText(), QStringLiteral("You set messages to auto-delete after 1 week."));
    QVERIFY(ours.names().isEmpty());

    const SystemRow off = systemRow(
        row(SystemMessageType::autoDeleteChanged, withMemberKey({QStringLiteral("ourOff"), QStringLiteral("0"), QStringLiteral("Bilal")}, bilal)));
    QCOMPARE(off.plainText(), QStringLiteral("You turned off auto-delete."));

    const SystemRow theirs = systemRow(row(
        SystemMessageType::autoDeleteChanged,
        withMemberKey({QStringLiteral("theirSet"), QString::number(3600), QStringLiteral("Bilal")}, bilal)));
    QCOMPARE(theirs.plainText(), QStringLiteral("Bilal set messages to auto-delete after 1 hour."));
    QCOMPARE(theirs.names().size(), 1);
    QCOMPARE(theirs.names().at(0).key, bilal.toString());
    QCOMPARE(shownName(theirs, 0), open + QStringLiteral("Bilal") + close);

    const SystemRow theirDefault = systemRow(row(
        SystemMessageType::autoDeleteChanged,
        withMemberKey({QStringLiteral("theirDefault"), QString::number(31 * 24 * 3600), QStringLiteral("Bilal")}, bilal)));
    QCOMPARE(theirDefault.plainText(),
             QStringLiteral("Bilal has auto-delete on for new chats: new messages here are deleted 1 month after they are sent."));
    const SystemRow ourDefault = systemRow(row(
        SystemMessageType::autoDeleteChanged,
        withMemberKey({QStringLiteral("ourDefault"), QString::number(2 * 24 * 3600), QStringLiteral("Bilal")}, bilal)));
    QCOMPARE(ourDefault.plainText(),
             QStringLiteral("Your default timer applies here: new messages are deleted 2 days after they are sent."));
    // The words of the row are what toString gives the log and a copy.
    QCOMPARE(theirs.text(), row(SystemMessageType::autoDeleteChanged,
                                withMemberKey({QStringLiteral("theirSet"), QString::number(3600), QStringLiteral("Bilal")}, bilal))
                                .toString());

    // Our own timer in a group: its lines on this device only.
    QCOMPARE(systemRow(row(SystemMessageType::autoDeleteChanged, {QStringLiteral("ownSet"), week, QString(), QString()}))
                 .plainText(),
             QStringLiteral("Your messages in this group are deleted 1 week after they are sent."));
    QCOMPARE(systemRow(row(SystemMessageType::autoDeleteChanged, {QStringLiteral("ownOff"), QStringLiteral("0"), QString(),
                                                                  QString()}))
                 .plainText(),
             QStringLiteral("You turned off auto-delete for your messages in this group."));
    QCOMPARE(systemRow(row(SystemMessageType::autoDeleteChanged, {QStringLiteral("ownDefault"), week, QString(),
                                                                  QString()}))
                 .plainText(),
             QStringLiteral("Your default timer applies here: your messages in this group are deleted 1 week after they "
                            "are sent."));
    QCoreApplication::removeTranslator(&english);
    // In Russian, the period in its plural form.
    QTranslator russian;
    QVERIFY(russian.load(QStringLiteral("ru"), QStringLiteral(":translations/")));
    QCoreApplication::installTranslator(&russian);
    const SystemRow ru = systemRow(row(SystemMessageType::autoDeleteChanged,
                                       withMemberKey({QStringLiteral("ourSet"), QString::number(5 * 24 * 3600), QString()}, bilal)));
    QCoreApplication::removeTranslator(&russian);
    QCOMPARE(ru.plainText(), QStringLiteral("Вы включили автоудаление сообщений: 5 дней."));
}

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 8, rule 3): the words a restore says of the messages whose end had
 * passed, in their plural forms.
 */
void TestAirSystemRow::aRestoreSaysHowManyMessagesHadBeenAutoDeleted()
{
    QTranslator english;
    QVERIFY(english.load(QStringLiteral("en"), QStringLiteral(":translations/")));
    QCoreApplication::installTranslator(&english);
    const QString one = AirStrings::text(AirStrings::Text::RestoreAutoDeleted, 1);
    const QString three = AirStrings::text(AirStrings::Text::RestoreAutoDeleted, 3);
    QCoreApplication::removeTranslator(&english);
    QCOMPARE(one, QStringLiteral("1 message had been auto-deleted."));
    QCOMPARE(three, QStringLiteral("3 messages had been auto-deleted."));

    QTranslator russian;
    QVERIFY(russian.load(QStringLiteral("ru"), QStringLiteral(":translations/")));
    QCoreApplication::installTranslator(&russian);
    const QString ruOne = AirStrings::text(AirStrings::Text::RestoreAutoDeleted, 1);
    const QString ruThree = AirStrings::text(AirStrings::Text::RestoreAutoDeleted, 3);
    const QString ruFive = AirStrings::text(AirStrings::Text::RestoreAutoDeleted, 5);
    QCoreApplication::removeTranslator(&russian);
    QCOMPARE(ruOne, QStringLiteral("1 сообщение уже было удалено автоудалением."));
    QCOMPARE(ruThree, QStringLiteral("3 сообщения уже были удалены автоудалением."));
    QCOMPARE(ruFive, QStringLiteral("5 сообщений уже были удалены автоудалением."));
}

/**
 * KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 26): the service line of a member list
 * hidden or made visible names the founder or the moderator who did it, isolated, with their key in
 * the group, in the words of the language shown; a key of a line no version knows shows nothing.
 */
void TestAirSystemRow::aChangeOfTheMemberListNamesWhoMadeIt()
{
    const SystemMessage hid = row(SystemMessageType::memberListChanged,
                                  withMemberKey({QStringLiteral("Bilal"), QStringLiteral("hid"), QString()}, bilal));
    const SystemRow hidRow = systemRow(hid);
    QCOMPARE(hidRow.plainText(), QStringLiteral("Bilal hid the member list"));
    QCOMPARE(hidRow.names().size(), 1);
    QCOMPARE(hidRow.names().at(0).key, bilal.toString());
    QCOMPARE(shownName(hidRow, 0), open + QStringLiteral("Bilal") + close);
    QCOMPARE(hid.toString(), QStringLiteral("Bilal hid the member list"));

    const SystemMessage showed =
        row(SystemMessageType::memberListChanged,
            withMemberKey({QStringLiteral("Bilal"), QStringLiteral("showed"), QString()}, bilal));
    QCOMPARE(systemRow(showed).plainText(), QStringLiteral("Bilal made the member list visible"));
    QCOMPARE(systemRow(showed).names().at(0).key, bilal.toString());
    // No name kept: the label of the key, as the other lines that name a member.
    const SystemRow nameless = systemRow(row(SystemMessageType::memberListChanged,
                                             withMemberKey({QString(), QStringLiteral("hid"), QString()}, bilal)));
    QCOMPARE(nameless.names().size(), 1);
    QVERIFY(!nameless.names().at(0).name.trimmed().isEmpty());
    QVERIFY(nameless.plainText().endsWith(QStringLiteral(" hid the member list")));
    QVERIFY(systemRow(row(SystemMessageType::memberListChanged,
                          withMemberKey({QStringLiteral("Bilal"), QStringLiteral("other"), QString()}, bilal)))
                .plainText()
                .isEmpty());

    // In Russian, as its translation says.
    QTranslator russian;
    QVERIFY(russian.load(QStringLiteral("ru"), QStringLiteral(":translations/")));
    QCoreApplication::installTranslator(&russian);
    const QString ruHid = systemRow(hid).plainText();
    const QString ruShowed = systemRow(showed).plainText();
    QCoreApplication::removeTranslator(&russian);
    QCOMPARE(ruHid, QStringLiteral("Bilal скрыл(а) список участников"));
    QCOMPARE(ruShowed, QStringLiteral("Bilal открыл(а) список участников"));
}

QTEST_GUILESS_MAIN(TestAirSystemRow)
#include "airsystemrow_test.moc"
