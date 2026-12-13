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

#include "src/widget/tool/chatquotepreview.h"
#include "src/chatlog/content/airlabel.h"
#include "src/widget/air/aircomposer.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/tool/chattextedit.h"
#include "src/widget/translator.h"

#include <QApplication>
#include <QDir>
#include <QImage>
#include <QSignalSpy>
#include <QVBoxLayout>
#include <QtTest/QtTest>

using AirTokens::Color;
using AirTokens::TextRole;
namespace Size = AirTokens::Size;
namespace Space = AirTokens::Space;

namespace {
/** A composer column of the given width with the quote above where the field would be. */
struct Column
{
    explicit Column(int width)
    {
        auto* const layout = new QVBoxLayout(&host);
        layout->setContentsMargins(0, 0, 0, 0);
        preview = new ChatQuotePreview(&host);
        layout->addWidget(preview);
        layout->addStretch();
        host.resize(width, 300);
        host.show();
    }

    QWidget host;
    ChatQuotePreview* preview = nullptr;
};

AirIconButton* closeOf(ChatQuotePreview* preview)
{
    return preview->findChild<AirIconButton*>(QStringLiteral("quotePreviewClose"));
}

int heightFor(int lines)
{
    const AirStyle& air = AirStyle::instance();
    return Space::s8 + air.lineHeight(TextRole::Caption) + Space::s2
           + lines * air.lineHeight(TextRole::Body) + Space::s8;
}

const QString longQuote = QStringLiteral(
    "Ассаляму алейкум всем! Материалы к четвергу в закрепе, а вторую часть доклада возьмёт "
    "Fatima, если успеет до среды. Список литературы лежит в общей папке, там же расписание "
    "встреч до конца месяца и ссылки на записи прошлых занятий.");
} // namespace

class TestChatQuotePreview : public QObject
{
    Q_OBJECT
private slots:
    void staysHiddenWithoutAQuote();
    void showsAQuoteAndTakesItAway();
    void takesOneLineOrTwo();
    void readsLineBreaksAsSpaces();
    void standsOnItsGroundWithoutFrameOrStripe();
    void closeIsAnIconWithAName();
    void closeStandsAtTheEndEdge();
    void showsAReplyOnOneLineUnderWhomItAnswers();
    void aReplyToYourOwnSaysYourselfAndSendsYourName();
    void aReplyThatNamesNobodySaysNoName();
    void aReplyAndAQuoteTakeEachOthersPlace();
    void anEditSaysEditingAndIsNoQuote();
    void anEditOfAPlaceShowsItByItsName();
    void aReplyToAFileQuotesItByItsKind();
    void aQuoteOfAVoiceNoteByItsFileSaysVoiceMessage();
    void screenshots();
};

void TestChatQuotePreview::staysHiddenWithoutAQuote()
{
    Column column(480);
    QVERIFY(!column.preview->isVisible());
    QSignalSpy changed(column.preview, &ChatQuotePreview::changed);
    column.preview->setQuoteText(QStringLiteral("   \n "));
    QVERIFY(!column.preview->hasQuote());
    QVERIFY(!column.preview->isVisible());
    QCOMPARE(changed.count(), 0);
}

void TestChatQuotePreview::showsAQuoteAndTakesItAway()
{
    Column column(480);
    QSignalSpy changed(column.preview, &ChatQuotePreview::changed);
    QSignalSpy cleared(column.preview, &ChatQuotePreview::cleared);
    column.preview->setQuoteText(QStringLiteral("  Материалы к четвергу в закрепе \n"));
    QVERIFY(column.preview->isVisible());
    QCOMPARE(column.preview->quoteText(), QStringLiteral("Материалы к четвергу в закрепе"));
    QCOMPARE(changed.count(), 1);

    AirIconButton* const close = closeOf(column.preview);
    QVERIFY(close);
    close->click();
    QVERIFY(!column.preview->hasQuote());
    QVERIFY(!column.preview->isVisible());
    QCOMPARE(cleared.count(), 1);
    QCOMPARE(changed.count(), 2);
}

void TestChatQuotePreview::takesOneLineOrTwo()
{
    Column column(480);
    column.preview->setQuoteText(QStringLiteral("Материалы к четвергу"));
    QCOMPARE(column.preview->shownLines(480).size(), 1);
    QCOMPARE(column.preview->heightForWidth(480), heightFor(1));
    QTRY_COMPARE(column.preview->height(), heightFor(1));

    column.preview->setQuoteText(longQuote);
    const QStringList lines = column.preview->shownLines(480);
    QCOMPARE(lines.size(), 2);
    // The second line is cut short: the words go on past it.
    QVERIFY(!longQuote.endsWith(lines.last()));
    QCOMPARE(column.preview->heightForWidth(480), heightFor(2));
    QTRY_COMPARE(column.preview->height(), heightFor(2));

    // Wide enough, the same words take fewer lines and the quote grows no taller than two.
    QVERIFY(column.preview->heightForWidth(4000) <= heightFor(2));
}

void TestChatQuotePreview::readsLineBreaksAsSpaces()
{
    Column column(480);
    column.preview->setQuoteText(QStringLiteral("Материалы\nк четвергу"));
    QCOMPARE(column.preview->shownLines(480), QStringList{QStringLiteral("Материалы к четвергу")});
}

void TestChatQuotePreview::standsOnItsGroundWithoutFrameOrStripe()
{
    Column column(480);
    column.preview->setQuoteText(QStringLiteral("Материалы к четвергу"));
    QTRY_COMPARE(column.preview->height(), heightFor(1));
    const QImage image = column.preview->grab().toImage();
    const qreal ratio = image.devicePixelRatio();
    const QColor sunken = AirStyle::instance().color(Color::Sunken);
    const int middle = qRound(column.preview->height() / 2.0 * ratio);
    // The start edge, where the old style put a green stripe, and the top and bottom edges, where
    // it put a frame: all ground.
    for (int x : {1, 2, 3, Space::s8}) {
        QCOMPARE(image.pixelColor(qRound(x * ratio), middle), sunken);
    }
    const int centre = qRound(column.preview->width() / 2.0 * ratio);
    const int inside = qCeil(ratio);
    QCOMPARE(image.pixelColor(centre, inside), sunken);
    QCOMPARE(image.pixelColor(centre, image.height() - 1 - inside), sunken);
    // The outermost pixels are the ground's antialiased edge, never a line of another colour.
    for (int y : {0, image.height() - 1}) {
        const QColor edge = image.pixelColor(centre, y);
        QVERIFY2(qAbs(edge.red() - sunken.red()) <= 8 && qAbs(edge.green() - sunken.green()) <= 8
                     && qAbs(edge.blue() - sunken.blue()) <= 8,
                 qPrintable(edge.name()));
    }
}

void TestChatQuotePreview::closeIsAnIconWithAName()
{
    Column column(480);
    AirIconButton* const close = closeOf(column.preview);
    QVERIFY(close);
    // A line icon, not a multiplication sign: the button has no text of its own.
    QVERIFY(close->text().isEmpty());
    QCOMPARE(close->accessibleName(), QStringLiteral("Cancel quote"));
    QCOMPARE(close->toolTip(), QStringLiteral("Cancel quote"));
    QCOMPARE(column.preview->accessibleName(), QStringLiteral("Quote"));
    column.preview->setQuoteText(QStringLiteral("Материалы к четвергу"));
    QCOMPARE(column.preview->accessibleDescription(), QStringLiteral("Материалы к четвергу"));
}

void TestChatQuotePreview::closeStandsAtTheEndEdge()
{
    Column column(480);
    column.preview->setQuoteText(QStringLiteral("Материалы к четвергу"));
    QTRY_COMPARE(column.preview->height(), heightFor(1));
    AirIconButton* const close = closeOf(column.preview);
    QCOMPARE(close->geometry().right(), column.preview->width() - Space::s4 - 1);
    QCOMPARE(close->size(), QSize(Size::control, Size::control));

    column.host.setLayoutDirection(Qt::RightToLeft);
    QTRY_COMPARE(close->geometry().left(), Space::s4);
}

namespace {
Air::ReplyMeta replyTo(const QString& name, const QString& words)
{
    Air::ReplyMeta meta;
    meta.localId = 42;
    meta.authorKey =
        QStringLiteral("0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF");
    meta.timeMs = 1763380800123;
    meta.authorName = name;
    meta.words = words;
    return meta;
}
} // namespace

/** KHANDAQ (0.2.58): "In reply to Yusuf" over one line of the words, as on the phones. */
void TestChatQuotePreview::showsAReplyOnOneLineUnderWhomItAnswers()
{
    Column column(480);
    QSignalSpy changed(column.preview, &ChatQuotePreview::changed);
    column.preview->setReply(replyTo(QStringLiteral("Yusuf"),
                                     longQuote + QStringLiteral("\n") + longQuote),
                             QStringLiteral("Yusuf"));
    QVERIFY(column.preview->isVisible());
    QVERIFY(column.preview->hasQuote());
    QVERIFY(column.preview->isReply());
    QCOMPARE(changed.count(), 1);
    QCOMPARE(column.preview->accessibleName(), QStringLiteral("In reply to \u2068Yusuf\u2069"));
    // The words it shows are the quote the header carries: on one line, cut at 200 characters.
    const QString quote = Air::replyQuote(longQuote + QStringLiteral("\n") + longQuote);
    QCOMPARE(column.preview->quoteText(), quote);
    QCOMPARE(quote.size(), 200);
    QCOMPARE(column.preview->accessibleDescription(), quote);
    QCOMPARE(column.preview->shownLines(480).size(), 1);
    QTRY_COMPARE(column.preview->height(), heightFor(1));

    AirIconButton* const close = closeOf(column.preview);
    QCOMPARE(close->toolTip(), QStringLiteral("Cancel reply"));
    QCOMPARE(close->accessibleName(), QStringLiteral("Cancel reply"));
    // Close takes the reply away.
    QSignalSpy cleared(column.preview, &ChatQuotePreview::cleared);
    close->click();
    QVERIFY(!column.preview->hasQuote());
    QVERIFY(!column.preview->isReply());
    QVERIFY(!column.preview->isVisible());
    QCOMPARE(cleared.count(), 1);
    QCOMPARE(changed.count(), 2);
    QCOMPARE(close->toolTip(), QStringLiteral("Cancel quote"));
}

/**
 * The bar says "In reply to yourself" (0.2.59: "In reply to" + "You" put "You" in the wrong grammatical
 * case in Russian); the header names you as the others know you, never "You" (iOS 0.2.56).
 */
void TestChatQuotePreview::aReplyToYourOwnSaysYourselfAndSendsYourName()
{
    Column column(480);
    column.preview->setReply(replyTo(QStringLiteral("Amina"),
                                     QStringLiteral("Материалы к четвергу")),
                             QStringLiteral("Amina"), true);
    QCOMPARE(column.preview->accessibleName(), QStringLiteral("In reply to yourself"));
    const QString head = Air::replyHead(column.preview->reply());
    QVERIFY(head.startsWith(QStringLiteral("[KQ|42|89ABCDEF|1763380800123|Amina]\n")));
    QVERIFY(!head.contains(QStringLiteral("You")));
    QCOMPARE(Air::readMessageText(head + QStringLiteral("ok")).replyName, QStringLiteral("Amina"));
}

/** KHANDAQ (02.12.2026, inbox #115): a head that names nobody has no name to say. */
void TestChatQuotePreview::aReplyThatNamesNobodySaysNoName()
{
    Column column(480);
    for (const QString& nobody : {QString(), QStringLiteral(" ")}) {
        column.preview->setReply(replyTo(nobody, QStringLiteral("at five")), nobody);
        QCOMPARE(column.preview->accessibleName(), QStringLiteral("Reply to a message"));
        QCOMPARE(column.preview->accessibleDescription(), QStringLiteral("at five"));
    }
    Translator::translate(QStringLiteral("ru"));
    const QString russian = column.preview->accessibleName();
    Translator::translate(QStringLiteral("en"));
    QCOMPARE(russian, QStringLiteral("Ответ на сообщение"));
}

/** One waits at a time: a reply takes the place of a quote, and a quote of a reply. */
void TestChatQuotePreview::aReplyAndAQuoteTakeEachOthersPlace()
{
    Column column(480);
    column.preview->setQuoteText(QStringLiteral("Материалы к четвергу"));
    column.preview->setReply(replyTo(QStringLiteral("Yusuf"), QStringLiteral("at five")),
                             QStringLiteral("Yusuf"));
    QVERIFY(column.preview->isReply());
    QCOMPARE(column.preview->quoteText(), QStringLiteral("at five"));
    // A new reply replaces the one before it.
    column.preview->setReply(replyTo(QStringLiteral("Mariam"), QStringLiteral("after the prayer")),
                             QStringLiteral("Mariam"));
    QCOMPARE(column.preview->accessibleName(), QStringLiteral("In reply to \u2068Mariam\u2069"));
    QCOMPARE(column.preview->reply().authorName, QStringLiteral("Mariam"));

    column.preview->setQuoteText(QStringLiteral("Материалы к четвергу"));
    QVERIFY(!column.preview->isReply());
    QCOMPARE(column.preview->accessibleName(), QStringLiteral("Quote"));
    QCOMPARE(closeOf(column.preview)->toolTip(), QStringLiteral("Cancel quote"));

    // A reply with no words to quote is no reply: what waited goes.
    column.preview->setReply(replyTo(QStringLiteral("Yusuf"), QStringLiteral(" \n ")),
                             QStringLiteral("Yusuf"));
    QVERIFY(!column.preview->hasQuote());
    QVERIFY(!column.preview->isVisible());

    // Clearing from outside, as Escape does, takes a reply away as well.
    column.preview->setReply(replyTo(QStringLiteral("Yusuf"), QStringLiteral("at five")),
                             QStringLiteral("Yusuf"));
    column.preview->clearQuote();
    QVERIFY(!column.preview->hasQuote());
    QVERIFY(!column.preview->isReply());
    QCOMPARE(column.preview->accessibleName(), QStringLiteral("Quote"));
}

/**
 * KHANDAQ (beta feedback 2026-11-22): a saved message being edited: "Editing" over one line of its
 * words, which Send does not hand over; the cross cancels it, and a quote takes its place.
 */
void TestChatQuotePreview::anEditSaysEditingAndIsNoQuote()
{
    using AirStrings::Text;
    Column column(480);
    QSignalSpy changed(column.preview, &ChatQuotePreview::changed);
    column.preview->setEdit(longQuote);
    QVERIFY(column.preview->isEdit());
    QVERIFY(!column.preview->hasQuote());
    QVERIFY(!column.preview->isReply());
    QVERIFY(column.preview->isVisible());
    QCOMPARE(changed.count(), 1);
    QCOMPARE(column.preview->accessibleName(), AirStrings::text(Text::NoteEditing));
    QCOMPARE(closeOf(column.preview)->toolTip(), AirStrings::text(Text::NoteEditCancel));
    QCOMPARE(closeOf(column.preview)->accessibleName(), AirStrings::text(Text::NoteEditCancel));
    QCOMPARE(column.preview->shownLines(480).size(), 1);
    QCOMPARE(column.preview->heightForWidth(480), heightFor(1));

    // The cross cancels it.
    QSignalSpy cleared(column.preview, &ChatQuotePreview::cleared);
    closeOf(column.preview)->click();
    QCOMPARE(cleared.count(), 1);
    QVERIFY(!column.preview->isEdit());
    QVERIFY(!column.preview->isVisible());
    QCOMPARE(column.preview->accessibleName(), QStringLiteral("Quote"));

    // A quote takes its place, and it a quote's; clearing it from outside takes it away.
    column.preview->setEdit(QStringLiteral("Buy dates\nand milk"));
    QCOMPARE(column.preview->quoteText(), QStringLiteral("Buy dates and milk"));
    column.preview->setQuoteText(QStringLiteral("Материалы к четвергу"));
    QVERIFY(!column.preview->isEdit());
    QVERIFY(column.preview->hasQuote());
    column.preview->setEdit(QStringLiteral("Buy dates"));
    QVERIFY(column.preview->isEdit());
    QVERIFY(!column.preview->hasQuote());
    changed.clear();
    column.preview->clearQuote();
    QCOMPARE(changed.count(), 1);
    QVERIFY(!column.preview->isEdit());
    QVERIFY(!column.preview->isVisible());

    // Words with nothing to show still say what is being done.
    column.preview->setEdit(QStringLiteral(" \n "));
    QVERIFY(column.preview->isEdit());
    QVERIFY(column.preview->isVisible());
    QCOMPARE(column.preview->accessibleName(), AirStrings::text(Text::NoteEditing));
}

/**
 * KHANDAQ (28.11.2026): words that are a place show in the bar as the transcript shows them, by
 * the name and the coordinates of the place, never as the words they came as; a screen reader
 * says the same.
 */
void TestChatQuotePreview::anEditOfAPlaceShowsItByItsName()
{
    Column column(480);
    const QString place = QStringLiteral("khandaq-location:39.23726,-123.15003");
    column.preview->setEdit(place);
    const QStringList lines = column.preview->shownLines(480);
    QCOMPARE(lines.size(), 1);
    QVERIFY2(!lines.first().contains(QStringLiteral("khandaq-location")), qPrintable(lines.first()));
    QVERIFY(lines.first().contains(QStringLiteral("-123.15003")));
    QCOMPARE(lines.first(), AirStrings::shownWords(place));
    QCOMPARE(column.preview->accessibleDescription(), AirStrings::shownWords(place));
}

/**
 * KHANDAQ (inbox #84): a reply to a file quotes it as Android does: a voice note, a video or a
 * photo by its kind, any other file by its name. The bar showed "voice_E4954286.file.m4a".
 * KHANDAQ (MSG-02): a sound by its kind too.
 */
void TestChatQuotePreview::aReplyToAFileQuotesItByItsKind()
{
    using AirStrings::Text;
    const QString voice = AirStrings::text(Text::VoiceNote);
    QCOMPARE(voice, QStringLiteral("Voice message"));
    QCOMPARE(AirStrings::quotedFileWords(QStringLiteral("voice_E4954286.file.m4a")), voice);
    QCOMPARE(AirStrings::quotedFileWords(QStringLiteral("VOICE_E4954286.FILE.M4A")), voice);
    QCOMPARE(AirStrings::quotedFileWords(QStringLiteral("IMG_0412.jpg")),
             AirStrings::text(Text::NotifyPhoto));
    QCOMPARE(AirStrings::quotedFileWords(QStringLiteral("clip.mp4")),
             AirStrings::text(Text::NotifyVideo));
    QCOMPARE(AirStrings::quotedFileWords(QStringLiteral("plan.pdf")), QStringLiteral("plan.pdf"));
    // KHANDAQ (MSG-02, tools/replies `labelsOnTheWire`): audio that is no voice note, and a name that
    // is nothing but the voice mark, are sounds by their kind, as the phones quote them; they kept
    // their names.
    QCOMPARE(AirStrings::quotedFileWords(QStringLiteral("song.m4a")), QStringLiteral("Audio"));
    QCOMPARE(AirStrings::quotedFileWords(QStringLiteral(".file.m4a")), QStringLiteral("Audio"));

    // The bar shows the words the reply goes out with, and a screen reader says them.
    Column column(480);
    column.preview->setReply(
        replyTo(QStringLiteral("Isa"),
                AirStrings::quotedFileWords(QStringLiteral("voice_E4954286.file.m4a"))),
        QStringLiteral("Isa"));
    QCOMPARE(column.preview->quoteText(), voice);
    QCOMPARE(column.preview->shownLines(480), QStringList{voice});
    QCOMPARE(column.preview->accessibleDescription(), voice);
    QVERIFY(Air::replyHead(column.preview->reply()).contains(QStringLiteral("\nVoice message\n")));
}

/**
 * KHANDAQ (inbox #84): iOS and the desktop up to 0.2.93 quote a voice note by the name of its file.
 * The bar over the field and the quote over the entry say "Voice message" for it; the words of
 * the head stay as they came. Words that only end like it, or a name that is nothing but the
 * mark, are shown as they are.
 */
void TestChatQuotePreview::aQuoteOfAVoiceNoteByItsFileSaysVoiceMessage()
{
    using AirStrings::Text;
    const QString voice = AirStrings::text(Text::VoiceNote);
    const QString name = QStringLiteral("voice_E4954286.file.m4a");
    QCOMPARE(AirStrings::shownQuote(name), voice);
    QCOMPARE(AirStrings::shownQuote(QStringLiteral(" voice_E4954286.file.m4a ")), voice);
    QCOMPARE(AirStrings::shownQuote(QStringLiteral(".file.m4a")), QStringLiteral(".file.m4a"));
    QCOMPARE(AirStrings::shownQuote(QStringLiteral("listen to voice_1.file.m4a")),
             QStringLiteral("listen to voice_1.file.m4a"));
    QCOMPARE(AirStrings::shownQuote(QStringLiteral("IMG_0412.jpg")), QStringLiteral("IMG_0412.jpg"));
    QCOMPARE(AirStrings::shownQuote(QStringLiteral("at five")), QStringLiteral("at five"));
    // A place still shows its name and coordinates.
    const QString place = QStringLiteral("khandaq-location:39.23726,-123.15003");
    QCOMPARE(AirStrings::shownQuote(place), AirStrings::shownWords(place));

    Column column(480);
    column.preview->setReply(replyTo(QStringLiteral("Isa"), name), QStringLiteral("Isa"));
    QCOMPARE(column.preview->shownLines(480), QStringList{voice});
    QCOMPARE(column.preview->accessibleDescription(), voice);
    QCOMPARE(column.preview->quoteText(), name);

    // The quote over the entry of a reply says it too.
    const Air::QuotedAuthor isa(Air::QuotedAuthor::Kind::Header, QStringLiteral("Isa"));
    AirQuote quote(isa, name);
    quote.setWidth(400);
    QCOMPARE(quote.getSpokenText(), AirStrings::spokenQuote(isa, voice));

    // Editing words of one's own that happen to be such a name shows them as they are.
    column.preview->setEdit(name);
    QCOMPARE(column.preview->shownLines(480), QStringList{name});
}

/**
 * KHANDAQ (28.11.2026): the bar over the field while a reply of ours is being edited, with its words
 * in the field under it and Save for Send (SPEC 28.11, item 1), as the composer holds them; drawn
 * into the folder KHANDAQ_TRANSCRIPT_SHOTS names, left to right and right to left.
 */
void TestChatQuotePreview::screenshots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_TRANSCRIPT_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_TRANSCRIPT_SHOTS names no folder for the pictures");
    }
    QVERIFY(QDir().mkpath(folder));
    for (const bool rightToLeft : {false, true}) {
        QWidget host;
        host.setLayoutDirection(rightToLeft ? Qt::RightToLeft : Qt::LeftToRight);
        auto* const layout = new QVBoxLayout(&host);
        layout->setContentsMargins(0, 0, 0, 0);
        auto* const field = new ChatTextEdit();
        field->setFrameStyle(QFrame::NoFrame);
        auto* const composer = new AirComposer(field, &host);
        auto* const preview = new ChatQuotePreview(&host);
        composer->addAbove(preview);
        layout->addWidget(composer);
        const QString words = rightToLeft ? QStringLiteral("نلتقي عند البوابة بعد صلاة العصر")
                                          : QStringLiteral("Six is better, see you at the gate");
        preview->setEdit(words);
        field->setPlainText(words);
        composer->setSaving(true);
        host.resize(560, host.sizeHint().height());
        host.show();
        QTRY_VERIFY(preview->height() > 0);
        QVERIFY(preview->isEdit());
        const QString name = QStringLiteral("editing-bar-%1-light.png")
                                 .arg(rightToLeft ? QStringLiteral("rtl") : QStringLiteral("ltr"));
        const QString path = QDir(folder).filePath(name);
        QVERIFY2(host.grab().toImage().save(path), qPrintable(path));
    }
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    // The Plex faces, as the app has them: the line heights the quote takes are theirs.
    AirStyle::installFonts();
    TestChatQuotePreview test;
    return QTest::qExec(&test, argc, argv);
}

#include "chatquotepreview_test.moc"
