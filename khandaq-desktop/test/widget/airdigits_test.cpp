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
#include "src/model/air/airlanguagelist.h"
#include "src/model/air/airmessagemenu.h"
#include "src/model/air/airmodel.h"
#include "src/model/air/airpreferences.h"
#include "src/model/names/namerules.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/air/airwraplabel.h"
#include "src/widget/translator.h"

#include <QApplication>
#include <QDateTime>
#include <QFont>
#include <QImage>
#include <QLabel>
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

/** The digits of `latin` in the system whose zero is `zero`; by default its ten, from 0 to 9. */
QString digitsOf(char16_t zero, const QString& latin = QStringLiteral("0123456789"))
{
    QString text = latin;
    for (QChar& character : text) {
        if (character >= QLatin1Char('0') && character <= QLatin1Char('9')) {
            character = QChar(static_cast<char16_t>(zero + (character.unicode() - u'0')));
        }
    }
    return text;
}

/**
 * The zero of the digits of our words, decided for the three clients (docs/APP-LANGUAGES.md,
 * section 2.5): Arabic-Indic in Arabic and Sindhi, Extended Arabic-Indic in Persian, Pashto and
 * Punjabi in Shahmukhi (pa_PK), 0 to 9 in every other language.
 */
char16_t decidedZero(const QString& code)
{
    if (code == QLatin1String("ar") || code == QLatin1String("sd")) {
        return u'٠';
    }
    if (code == QLatin1String("fa") || code == QLatin1String("ps") || code == QLatin1String("pa_PK")) {
        return u'۰';
    }
    return u'0';
}

/** Whether every decimal digit of the text is one of the system whose zero is `zero`. */
bool onlyDigitsOf(const QString& text, char16_t zero)
{
    for (const QChar character : text) {
        if (character.category() == QChar::Number_DecimalDigit
            && character.unicode() != zero + character.digitValue()) {
            return false;
        }
    }
    return true;
}

/** Whether the text holds a letter of the Latin script. */
bool hasLatinLetter(const QString& text)
{
    for (const QChar character : text) {
        if (character.isLetter() && character.script() == QChar::Script_Latin) {
            return true;
        }
    }
    return false;
}

/**
 * Which end of a line of text, drawn large, holds its full stop: the end whose first run of ink is
 * the narrowest and the lowest. A line laid out right to left ends at its left.
 */
bool fullStopAtTheLeft(const QImage& image)
{
    const QColor ground = image.pixelColor(0, 0);
    const auto rowsOfInk = [&image, &ground](int x, int* top, int* bottom) {
        bool inked = false;
        for (int y = 0; y < image.height(); ++y) {
            const QColor pixel = image.pixelColor(x, y);
            if (std::abs(pixel.red() - ground.red()) + std::abs(pixel.green() - ground.green())
                    + std::abs(pixel.blue() - ground.blue())
                > 120) {
                *top = inked ? std::min(*top, y) : y;
                *bottom = y;
                inked = true;
            }
        }
        return inked;
    };
    // The height of the first run of ink from one end, up to the first column without ink.
    const auto firstRun = [&image, &rowsOfInk](bool fromTheLeft) {
        int top = image.height();
        int bottom = -1;
        bool started = false;
        for (int step = 0; step < image.width(); ++step) {
            const int x = fromTheLeft ? step : image.width() - 1 - step;
            int columnTop = 0;
            int columnBottom = 0;
            if (rowsOfInk(x, &columnTop, &columnBottom)) {
                top = std::min(top, columnTop);
                bottom = std::max(bottom, columnBottom);
                started = true;
            } else if (started) {
                break;
            }
        }
        return bottom - top + 1;
    };
    return firstRun(true) < firstRun(false);
}

/** The words drawn by a label of 40 px type, right to left as the app is. */
QImage drawnBy(QLabel& label, const QString& words)
{
    QFont large = label.font();
    large.setPixelSize(40);
    label.setFont(large);
    label.setLayoutDirection(Qt::RightToLeft);
    label.setText(words);
    label.resize(640, 80);
    return label.grab().toImage();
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
    void howLongAgoTakesTheFormOfItsNumber();
    void theNoteOfHistoryForNewMembersWritesItsNumbersInTheLanguage();
    void theDigitsOfOurWordsAreTheDecidedOnesNotQtsOwn();
    void eachLanguageOfTheSetWritesItsDayMarkInItsOwnWords();
    void aLanguageOfTheSetIsMirroredByItsDirectionTranslatedOrNot();
    void punjabiIsWrittenInShahmukhiRightToLeftAndGurmukhiIsNot();
    void aValueStandsAloneInWordsWrittenRightToLeft();
    void ourWordsThatStartInLatinReadRightToLeftInALabel();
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

/**
 * KHANDAQ (task 25): how long ago a contact was here is a count, as on the phones (plurals,
 * stringsdict): a language whose words change with the number says one minute and five minutes
 * apart, and the count is in the digits of the language.
 */
void TestAirDigits::howLongAgoTakesTheFormOfItsNumber()
{
    using Air::Reach;
    const qint64 minute = 60;
    const qint64 hour = 60 * minute;
    const qint64 day = 24 * hour;

    Translator::translate(QStringLiteral("sw"));
    QCOMPARE(AirStrings::reachText(Reach::away(minute)), QStringLiteral("dak. 1 iliyopita"));
    QCOMPARE(AirStrings::reachText(Reach::away(5 * minute)), QStringLiteral("dak. 5 zilizopita"));
    QCOMPARE(AirStrings::reachText(Reach::away(hour)), QStringLiteral("saa 1 iliyopita"));
    QCOMPARE(AirStrings::reachText(Reach::away(3 * hour)), QStringLiteral("saa 3 zilizopita"));
    QCOMPARE(AirStrings::reachText(Reach::away(day)), QStringLiteral("siku 1 iliyopita"));
    QCOMPARE(AirStrings::reachText(Reach::away(2 * day)), QStringLiteral("siku 2 zilizopita"));

    Translator::translate(QStringLiteral("ha"));
    QCOMPARE(AirStrings::reachText(Reach::away(minute)), QStringLiteral("minti 1 da ya wuce"));
    QCOMPARE(AirStrings::reachText(Reach::away(7 * minute)), QStringLiteral("minti 7 da suka wuce"));

    Translator::translate(QStringLiteral("so"));
    QCOMPARE(AirStrings::reachText(Reach::away(day)), QStringLiteral("1 maalin ka hor"));
    QCOMPARE(AirStrings::reachText(Reach::away(4 * day)), QStringLiteral("4 maalmood ka hor"));

    Translator::translate(QStringLiteral("ru"));
    QCOMPARE(AirStrings::reachText(Reach::away(21 * minute)), QStringLiteral("21 мин назад"));
    QCOMPARE(AirStrings::reachText(Reach::away(day)), QStringLiteral("1 дн назад"));

    Translator::translate(QStringLiteral("ar"));
    QCOMPARE(AirStrings::reachText(Reach::away(2 * minute)), QStringLiteral("منذ ٢ د"));
    QCOMPARE(AirStrings::reachText(Reach::away(11 * hour)), QStringLiteral("منذ ١١ س"));

    Translator::translate(QStringLiteral("zh_CN"));
    QCOMPARE(AirStrings::reachText(Reach::away(3 * day)), QStringLiteral("3 天前"));

    Translator::translate(QStringLiteral("en"));
    QCOMPARE(AirStrings::reachText(Reach::away(minute)), QStringLiteral("1 min ago"));
    QCOMPARE(AirStrings::reachText(Reach::away(5 * hour)), QStringLiteral("5 h ago"));
    QCOMPARE(AirStrings::reachText(Reach::away(6 * day)), QStringLiteral("6 d ago"));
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

/**
 * KHANDAQ (task 25, batch 0): the digits of our words come from the table decided for the three
 * clients (docs/APP-LANGUAGES.md, section 2.5), not from Qt's CLDR, which writes Bengali in
 * Bengali digits where the table has 0 to 9.
 */
void TestAirDigits::theDigitsOfOurWordsAreTheDecidedOnesNotQtsOwn()
{
    const char* const codes[] = {"ar", "fa", "ps", "bn", "ur", "hi", "en", "pa_PK", "sd", "ug", "ku", "yo"};
    const char16_t others[] = {u'0', u'٠', u'۰', u'০', u'०'};
    for (const char* const code : codes) {
        const QLocale locale(QLatin1String{code});
        const QString expected = digitsOf(decidedZero(QLatin1String{code}));
        // From 0 to 9 and from the digits of any other system alike.
        for (const char16_t other : others) {
            QCOMPARE(AirStrings::localDigits(digitsOf(other), locale), expected);
        }
        // In the language of the app too.
        Translator::translate(QLatin1String{code});
        QCOMPARE(AirStrings::appNumber(1234),
                 digitsOf(decidedZero(QLatin1String{code}), QStringLiteral("1234")));
        // The count of a text in plural forms, which Qt writes in 0 to 9.
        const QString members = AirStrings::text(Text::GroupMembersCount, 7);
        QVERIFY2(members.contains(digitsOf(decidedZero(QLatin1String{code}), QStringLiteral("7")))
                     && onlyDigitsOf(members, decidedZero(QLatin1String{code})),
                 qPrintable(QLatin1String{code} + QLatin1Char(' ') + members));
        // A size: the table's digits with the decimal mark of the language.
        const QString size = AirStrings::byteSizeText(12600000, locale);
        QVERIFY2(size.contains(digitsOf(decidedZero(QLatin1String{code}), QStringLiteral("12")))
                     && onlyDigitsOf(size, decidedZero(QLatin1String{code})),
                 qPrintable(QLatin1String{code} + QLatin1Char(' ') + size));
    }
}

/**
 * KHANDAQ (task 25, batch 0): the day mark of every language of the set (tools/site-i18n/
 * languages.json) names the month in that language, with no Latin month in a language of another
 * script, its numbers in the table's digits; Chinese and Japanese write the year, the month and the
 * day with their own signs. The short day of a file's line follows the same rule.
 */
void TestAirDigits::eachLanguageOfTheSetWritesItsDayMarkInItsOwnWords()
{
    const QDate lastYear(2025, 11, 12);
    const QDate today(2026, 11, 20);
    const QDateTime now(today, QTime(20, 0));
    // Every language of the set, by the desktop's codes (Chinese is zh_CN).
    for (const AirLanguageList::Language& language : AirLanguageList::LANGUAGES) {
        const QString code = QLatin1String{language.code};
        const QLocale locale(code);
        // Qt knows the language: no fallback to the C locale and its English months.
        QVERIFY2(locale.language() != QLocale::C, language.code);
        const char16_t zero = language.zero;
        const bool hanDate =
            locale.language() == QLocale::Chinese || locale.language() == QLocale::Japanese;

        const QString withYear = AirStrings::dayMarkText(lastYear, today, locale);
        const QString thisYear = AirStrings::dayMarkText(QDate(2026, 11, 12), today, locale);
        const QString shortDay = AirStrings::attachmentMetaText(
            1000, QDateTime(QDate(2026, 11, 12), QTime(18, 5)).toMSecsSinceEpoch(), now, locale,
            QStringLiteral("H:mm"));
        const QString said = code + QStringLiteral(": ") + withYear + QStringLiteral(" | ")
                             + thisYear + QStringLiteral(" | ") + shortDay;
        if (hanDate) {
            QCOMPARE(withYear, digitsOf(zero, QStringLiteral("2025")) + QStringLiteral("年")
                                   + digitsOf(zero, QStringLiteral("11")) + QStringLiteral("月")
                                   + digitsOf(zero, QStringLiteral("12")) + QStringLiteral("日"));
            const QString monthAndDay = digitsOf(zero, QStringLiteral("11")) + QStringLiteral("月")
                                        + digitsOf(zero, QStringLiteral("12")) + QStringLiteral("日");
            QVERIFY2(shortDay.contains(monthAndDay), qPrintable(said));
        } else {
            QVERIFY2(withYear.contains(locale.monthName(11)), qPrintable(said));
        }
        QVERIFY2(withYear.contains(digitsOf(zero, QStringLiteral("2025")))
                     && withYear.contains(digitsOf(zero, QStringLiteral("12"))),
                 qPrintable(said));
        QVERIFY2(!thisYear.contains(digitsOf(zero, QStringLiteral("2026"))), qPrintable(said));
        QVERIFY2(onlyDigitsOf(withYear, zero) && onlyDigitsOf(thisYear, zero)
                     && onlyDigitsOf(shortDay, zero),
                 qPrintable(said));
        if (locale.script() != QLocale::LatinScript) {
            QVERIFY2(!hasLatinLetter(withYear) && !hasLatinLetter(thisYear), qPrintable(said));
        }
    }
}

/**
 * KHANDAQ (task 25, batch 0): the direction of a language of the set is its "dir" in
 * tools/site-i18n/languages.json, whether its translation is whole, partial or not built: Persian,
 * Urdu and Pashto are mirrored as Arabic is, with no .qm of theirs in the app today. A language
 * outside the set follows the word its translation gives "LTR".
 */
void TestAirDigits::aLanguageOfTheSetIsMirroredByItsDirectionTranslatedOrNot()
{
    int rightToLeft = 0;
    for (const AirLanguageList::Language& language : AirLanguageList::LANGUAGES) {
        Translator::translate(QLatin1String{language.code});
        QVERIFY2(QGuiApplication::layoutDirection()
                     == (language.rightToLeft ? Qt::RightToLeft : Qt::LeftToRight),
                 language.code);
        rightToLeft += language.rightToLeft ? 1 : 0;
    }
    // ar, ur, fa, ps, and since 09.12.2026 pnb (pa_PK), sd and ug.
    QCOMPARE(rightToLeft, 7);
    Translator::translate(QStringLiteral("he"));
    QCOMPARE(QGuiApplication::layoutDirection(), Qt::LeftToRight);
    QVERIFY(Air::rightToLeft(QStringLiteral("he"), QStringLiteral("RTL")));
    // The list wins for a language of the set, the word outside it.
    QVERIFY(Air::rightToLeft(QStringLiteral("fa_IR"), QStringLiteral("LTR")));
    QVERIFY(!Air::rightToLeft(QStringLiteral("de"), QStringLiteral("RTL")));
    Translator::translate(QStringLiteral("en"));
    QCOMPARE(QGuiApplication::layoutDirection(), Qt::LeftToRight);
}

/**
 * KHANDAQ (09.12.2026, docs/APP-LANGUAGES.md section 9): Punjabi in Shahmukhi is pa_PK on the
 * desktop, the locale Qt knows it by (Qt 5.15 makes "pnb" the C locale, with English months): its
 * day marks name the month in Shahmukhi, its numbers are in Extended Arabic-Indic digits, from
 * ۰ to ۹, and the interface reads right to left. A Gurmukhi locale (pa, pa_IN) is no language of
 * the set: 0 to 9, left to right, its own months.
 */
void TestAirDigits::punjabiIsWrittenInShahmukhiRightToLeftAndGurmukhiIsNot()
{
    Translator::translate(QStringLiteral("pa_PK"));
    QCOMPARE(QGuiApplication::layoutDirection(), Qt::RightToLeft);
    const QLocale punjabi = Translator::locale();
    QCOMPARE(punjabi.name(), QStringLiteral("pa_PK"));
    QCOMPARE(punjabi.script(), QLocale::ArabicScript);
    QCOMPARE(AirStrings::zeroDigit(punjabi), QChar(0x06F0));
    QCOMPARE(AirStrings::localDigits(QStringLiteral("0123456789"), punjabi), QStringLiteral("۰۱۲۳۴۵۶۷۸۹"));
    QCOMPARE(AirStrings::appNumber(1234), QStringLiteral("۱۲۳۴"));
    const QString day = AirStrings::dayMarkText(QDate(2025, 12, 8), QDate(2026, 11, 20), punjabi);
    // "۸ دسمبر ۲۰۲۵": December in Shahmukhi, neither English ("December") nor Russian nor Gurmukhi.
    QVERIFY2(day.contains(QStringLiteral("دسمبر")) && day.contains(QStringLiteral("۲۰۲۵"))
                 && day.contains(QStringLiteral("۸")) && onlyDigitsOf(day, u'۰') && !hasLatinLetter(day)
                 && !day.contains(QStringLiteral("дек")),
             qPrintable(day));

    for (const char* const gurmukhi : {"pa", "pa_IN"}) {
        const QLocale locale{QLatin1String(gurmukhi)};
        QCOMPARE(locale.script(), QLocale::GurmukhiScript);
        QCOMPARE(AirStrings::zeroDigit(locale), QLatin1Char('0'));
        QCOMPARE(AirStrings::localDigits(QStringLiteral("۱۲"), locale), QStringLiteral("12"));
        Translator::translate(QLatin1String(gurmukhi));
        QVERIFY2(QGuiApplication::layoutDirection() == Qt::LeftToRight, gurmukhi);
    }
}

/**
 * KHANDAQ (task 25, batch 0): in a language written right to left a value put into our words stands
 * between FSI and PDI, so its sign stays with it ("-30dB", not "30dB-"; "#A1B2C3", not "A1B2C3#"),
 * in the digits of the language; written left to right it stays as it is.
 */
void TestAirDigits::aValueStandsAloneInWordsWrittenRightToLeft()
{
    const QString fsi(QChar(0x2068));
    const QString pdi(QChar(0x2069));
    const QStringList values{QStringLiteral("-30dB"), QStringLiteral("#A1B2C3"),
                             QStringLiteral("photo.jpg")};
    int rightToLeft = 0;
    for (const AirLanguageList::Language& language : AirLanguageList::LANGUAGES) {
        Translator::translate(QLatin1String{language.code});
        for (const QString& value : values) {
            QCOMPARE(AirStrings::isolatedValue(value),
                     language.rightToLeft ? fsi + value + pdi : value);
        }
        rightToLeft += language.rightToLeft ? 1 : 0;
    }
    // ar, ur, fa, ps, and since 09.12.2026 pnb (pa_PK), sd and ug.
    QCOMPARE(rightToLeft, 7);
    Translator::translate(QStringLiteral("ar"));
    QCOMPARE(AirStrings::decibelText(-30), fsi + QStringLiteral("-٣٠dB") + pdi);
    QCOMPARE(AirStrings::decibelText(12), fsi + QStringLiteral("+١٢dB") + pdi);
    Translator::translate(QStringLiteral("fa"));
    QCOMPARE(AirStrings::decibelText(-30), fsi + QStringLiteral("-۳۰dB") + pdi);
    Translator::translate(QStringLiteral("en"));
    QCOMPARE(AirStrings::decibelText(-30), QStringLiteral("-30dB"));
    QCOMPARE(AirStrings::decibelText(0), QStringLiteral("0dB"));
}

/**
 * KHANDAQ (task 25, batch 0, the Pashto reader): in Persian, Urdu and Pashto many of our texts
 * start with a Latin word ("PIN ناسم دی."). A label takes the direction of its text from its first
 * strong letter, so such a text laid out left to right, its full stop at the right and its Latin
 * subject read last. Our words, in a language written right to left, start with a right-to-left mark then
 * (AirStrings::inAppDirection, which text() applies); what people wrote keeps its own direction.
 */
void TestAirDigits::ourWordsThatStartInLatinReadRightToLeftInALabel()
{
    const QString words = QStringLiteral("PIN ناسم دی.");
    const QChar mark(0x200F);
    for (const char* const code : {"ar", "fa"}) {
        Translator::translate(QLatin1String{code});
        QVERIFY(QGuiApplication::layoutDirection() == Qt::RightToLeft);
        const QString shown = AirStrings::inAppDirection(words);
        QCOMPARE(shown, mark + words);
        // As they were, a label lays them out left to right; shown, right to left, in a QLabel and
        // in an AirWrapLabel alike.
        QLabel plain;
        QVERIFY2(!fullStopAtTheLeft(drawnBy(plain, words)), code);
        QLabel label;
        QVERIFY2(fullStopAtTheLeft(drawnBy(label, shown)), code);
        AirWrapLabel wrapping;
        QVERIFY2(fullStopAtTheLeft(drawnBy(wrapping, shown)), code);
        // Words that start right to left, an argument or a name put in before the words: as they
        // are.
        for (const QString& same :
             {QStringLiteral("ناسم PIN."), QStringLiteral("%1 ناسم دی."),
              QStringLiteral("%L2 ناسم"),
              Names::isolate(QStringLiteral("Amina")) + QStringLiteral(" ناسم دی."),
              QStringLiteral("12:05")}) {
            QCOMPARE(AirStrings::inAppDirection(same), same);
        }
        QCOMPARE(AirStrings::inAppDirection(QStringLiteral("%n PIN")),
                 mark + QStringLiteral("%n PIN"));
    }
    // text() gives our words so: the one Arabic text that starts in Latin, the name of the type.
    Translator::translate(QStringLiteral("ar"));
    QCOMPARE(AirStrings::text(Text::SettingsFontPlex), mark + QStringLiteral("Plex"));
    // What goes on the wire has no mark.
    QCOMPARE(AirStrings::wireText(Text::SettingsFontPlex), QStringLiteral("Plex"));
    // Written left to right, nothing changes.
    Translator::translate(QStringLiteral("en"));
    QCOMPARE(AirStrings::inAppDirection(words), words);
    QCOMPARE(AirStrings::text(Text::SettingsFontPlex), QStringLiteral("Plex"));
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
