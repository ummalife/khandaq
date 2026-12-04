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

// KHANDAQ (UX-1, 02.12.2026): the digits of the app's language (DESIGN.md, Digits and Bubbles):
// times, dates, lengths, counts and sizes in Arabic-Indic digits in Arabic, 0 to 9 in English.

#include "src/model/air/airconversation.h"
#include "src/model/air/airgroup.h"
#include "src/model/air/airgroupsettings.h"
#include "src/model/air/airmessagemenu.h"
#include "src/model/air/airmodel.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/translator.h"

#include <QApplication>
#include <QDateTime>
#include <QLocale>
#include <QtTest/QtTest>

using AirStrings::Text;

namespace {
/** Whether the text holds a digit from 0 to 9. */
bool hasLatinDigit(const QString& text)
{
    for (const QChar character : text) {
        if (character >= QLatin1Char('0') && character <= QLatin1Char('9')) {
            return true;
        }
    }
    return false;
}

/** A group of `total` members with `online` of the others online, as the header gets it. */
Air::GroupReach groupOf(int total, int online)
{
    Air::GroupReach reach;
    reach.total = total;
    reach.online = online;
    reach.connected = true;
    return reach;
}
} // namespace

class TestAirDigits : public QObject
{
    Q_OBJECT

private slots:
    void initTestCase();
    void cleanup();

    void eachDigitIsWrittenInTheDigitsOfTheLanguage();
    void countsLengthsAndHoursFollowTheLanguageOfTheApp();
    void aTextStillToFillKeepsItsPlaces();
    void datesTimesAndSizesFollowTheLanguageTheyAreGiven();
    void englishKeepsZeroToNine();
    void theNoteOfHistoryForNewMembersWritesItsNumbersInTheLanguage();
};

void TestAirDigits::initTestCase()
{
    Q_INIT_RESOURCE(translations);
}

void TestAirDigits::cleanup()
{
    Translator::translate(QStringLiteral("en"));
}

void TestAirDigits::eachDigitIsWrittenInTheDigitsOfTheLanguage()
{
    const QLocale arabic(QStringLiteral("ar"));
    QCOMPARE(AirStrings::localDigits(QStringLiteral("18:05"), arabic), QStringLiteral("١٨:٠٥"));
    // From the other digits of the Arabic script as well, and back to 0 to 9 after a switch.
    QCOMPARE(AirStrings::localDigits(QStringLiteral("۱۸"), arabic), QStringLiteral("١٨"));
    QCOMPARE(AirStrings::localDigits(QStringLiteral("١٨:٠٥"), QLocale(QStringLiteral("ru"))),
             QStringLiteral("18:05"));
    QCOMPARE(AirStrings::localDigits(QStringLiteral("12"), QLocale(QStringLiteral("fa"))),
             QStringLiteral("۱۲"));
    // What is not a decimal digit stays: a letter, a superscript, a sign.
    QCOMPARE(AirStrings::localDigits(QStringLiteral("x² +"), arabic), QStringLiteral("x² +"));
}

void TestAirDigits::countsLengthsAndHoursFollowTheLanguageOfTheApp()
{
    Translator::translate(QStringLiteral("ar"));

    QCOMPARE(AirStrings::appNumber(6), QStringLiteral("٦"));
    // No separator of thousands: a count reads as one number.
    QCOMPARE(AirStrings::appNumber(1234), QStringLiteral("١٢٣٤"));
    QCOMPARE(AirStrings::durationText(65), QStringLiteral("١:٠٥"));
    QCOMPARE(AirStrings::durationText(3729), QStringLiteral("١:٠٢:٠٩"));
    QCOMPARE(AirPaint::countText(7), QStringLiteral("٧"));
    QCOMPARE(AirPaint::countText(120), QStringLiteral("٩٩+"));

    const QString online = AirStrings::reachText(Air::Reach::group(6));
    QVERIFY2(online.contains(QStringLiteral("٦")) && !hasLatinDigit(online), qPrintable(online));
    const QString header = AirStrings::groupHeaderText(groupOf(7, 6));
    QVERIFY2(header.contains(QStringLiteral("٧")) && header.contains(QStringLiteral("٦"))
                 && !hasLatinDigit(header),
             qPrintable(header));
    const QString note = AirStrings::groupMembersNote(groupOf(7, 3));
    QVERIFY2(!note.isEmpty() && !hasLatinDigit(note), qPrintable(note));
    const QString members = AirStrings::text(Text::GroupMembersCount, 7);
    QVERIFY2(members.contains(QStringLiteral("٧")) && !hasLatinDigit(members), qPrintable(members));
}

void TestAirDigits::aTextStillToFillKeepsItsPlaces()
{
    Translator::translate(QStringLiteral("ar"));
    // "%n messages from %1": the count is in Arabic digits, the place of %1 stays.
    const QString words = AirStrings::text(Text::NotifyMessagesFrom, 3);
    QVERIFY2(words.contains(QStringLiteral("%1")), qPrintable(words));
    const QString filled = words.arg(AirStrings::appNumber(5));
    QVERIFY2(!filled.contains(QLatin1Char('%')) && !hasLatinDigit(filled), qPrintable(filled));
}

void TestAirDigits::datesTimesAndSizesFollowTheLanguageTheyAreGiven()
{
    const QLocale arabic(QStringLiteral("ar"));
    const QString day = AirStrings::dayMarkText(QDate(2026, 11, 2), QDate(2026, 11, 11), arabic);
    QVERIFY2(day.contains(QStringLiteral("٢")) && !hasLatinDigit(day), qPrintable(day));

    const QDateTime now(QDate(2026, 11, 11), QTime(20, 0));
    const QDateTime at(QDate(2026, 11, 11), QTime(18, 5));
    const QString footer = AirStrings::messageFooterText(
        Air::MessageFooter(Air::FooterState::Read, at.toMSecsSinceEpoch()), now, arabic,
        QStringLiteral("H:mm"));
    QVERIFY2(footer.contains(QStringLiteral("١٨:٠٥")) && !hasLatinDigit(footer),
             qPrintable(footer));

    // The digits and the decimal mark of the language, as Android writes a size.
    const QString size = AirStrings::byteSizeText(12600000, arabic);
    QVERIFY2(size.contains(QStringLiteral("١٢٫٦")) && !hasLatinDigit(size), qPrintable(size));
}

void TestAirDigits::englishKeepsZeroToNine()
{
    Translator::translate(QStringLiteral("ar"));
    Translator::translate(QStringLiteral("en"));
    QCOMPARE(AirStrings::appNumber(6), QStringLiteral("6"));
    QCOMPARE(AirStrings::durationText(65), QStringLiteral("1:05"));
    QCOMPARE(AirPaint::countText(120), QStringLiteral("99+"));
    QCOMPARE(AirStrings::reachText(Air::Reach::group(6)), QStringLiteral("6 online"));
    QCOMPARE(AirStrings::localDigits(QStringLiteral("١٨:٠٥"), QLocale(QStringLiteral("en"))),
             QStringLiteral("18:05"));
}

/**
 * KHANDAQ (inbox #137, 04.12.2026): the note under Visible of History for new members has its
 * numbers as places, filled in the digits of the language (docs/DESIGN-history-new-members.md,
 * section 6): Arabic-Indic in Arabic, 0 to 9 in Russian and Chinese, each in its own words. The
 * note of Hidden in a public group says two hours in words in Arabic, with no digit.
 */
void TestAirDigits::theNoteOfHistoryForNewMembersWritesItsNumbersInTheLanguage()
{
    using Air::NewMemberHistorySetting::Note;
    using Air::NewMemberHistorySetting::noteText;
    Translator::translate(QStringLiteral("ar"));
    const QString arabic = noteText(Note::Visible);
    QCOMPARE(arabic, QStringLiteral("يحصل الأعضاء الجدد على ما يصل إلى ٥٠٠ رسالة من آخر ٧ أيام من "
                                    "عضو متصل."));
    QVERIFY2(!hasLatinDigit(arabic), qPrintable(arabic));
    const QString hours = noteText(Note::HiddenPublic);
    QVERIFY2(hours.contains(QStringLiteral("ساعتين")) && !hasLatinDigit(hours), qPrintable(hours));

    Translator::translate(QStringLiteral("ru"));
    QCOMPARE(noteText(Note::Visible),
             QStringLiteral("Новые участники получат до 500 сообщений за последние 7 дней от "
                            "участника в сети."));
    QCOMPARE(noteText(Note::HiddenPrivate),
             QStringLiteral("Новые участники не получат более ранних сообщений."));

    Translator::translate(QStringLiteral("zh_CN"));
    QCOMPARE(noteText(Note::Visible),
             QStringLiteral("新成员可从在线成员处获取最近 7 天内最多 500 条消息。"));
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    TestAirDigits test;
    return QTest::qExec(&test, argc, argv);
}

#include "airdigits_test.moc"
