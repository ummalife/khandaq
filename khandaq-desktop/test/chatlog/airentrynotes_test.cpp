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

#include "src/chatlog/content/airlabel.h"
#include "src/model/air/airmessagemarks.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"

#include <QApplication>
#include <QImage>
#include <QPainter>
#include <QtTest/QtTest>

#include <cmath>
#include <utility>
#include <vector>

using AirTokens::Color;
namespace Size = AirTokens::Size;
namespace Space = AirTokens::Space;

namespace {
/** The marks of an entry: each emoji with as many people as given, each person one reaction. */
Air::EntryMarks reacted(const std::vector<std::pair<QString, int>>& reactions, bool edited = false)
{
    Air::EntryMarks marks;
    marks.edited = edited;
    int person = 0;
    for (const auto& reaction : reactions) {
        for (int i = 0; i < reaction.second; ++i) {
            marks.react(QStringLiteral("person-%1").arg(person++), reaction.first, true);
        }
    }
    return marks;
}

/** The height of a chip: a line of the caption and 4 px over and under it. */
qreal chipHeight()
{
    return Space::s4 + AirStyle::instance().lineHeight(AirTokens::TextRole::Caption) + Space::s4;
}

/** One reaction of one person each, of as many emoji as given. */
std::vector<std::pair<QString, int>> manyReactions()
{
    std::vector<std::pair<QString, int>> many;
    for (const QString& emoji :
         {QStringLiteral("\U0001F600"), QStringLiteral("\U0001F601"), QStringLiteral("\U0001F602"),
          QStringLiteral("\U0001F603"), QStringLiteral("\U0001F604"), QStringLiteral("\U0001F605"),
          QStringLiteral("\U0001F606"), QStringLiteral("\U0001F607")}) {
        many.emplace_back(emoji, 1);
    }
    return many;
}

/** The notes painted at width on the ground of the log. */
QImage painted(AirEntryNotes& notes, int width)
{
    notes.setWidth(width);
    const int height = static_cast<int>(std::ceil(notes.boundingRect().height()));
    QImage image(width, qMax(1, height), QImage::Format_ARGB32_Premultiplied);
    image.fill(AirStyle::instance().color(Color::Bg));
    QPainter painter(&image);
    notes.paint(&painter, nullptr, nullptr);
    painter.end();
    return image;
}

const QString writingHand = QStringLiteral("✍️");
const QString thumbsUp = QStringLiteral("\U0001F44D");
} // namespace

/**
 * The reactions under an entry on the desktop (0.2.61): chips as the phones draw them, the count
 * after the emoji, and an emoji the smiley pack has no picture of drawn in the emoji font. They
 * were a line of label text in ink-2, where the ✍️ of an iPhone came out as a small grey ✍ that
 * nobody took for a reaction. KHANDAQ (01.12.2026, #102): each on the fill of a bubble, in rows
 * under it.
 */
class TestAirEntryNotes : public QObject
{
    Q_OBJECT
private slots:
    void cleanup();

    void chipsTakeALineOfTheirOwn();
    void eachReactionIsAChipFromTheStartEdge();
    void aChipStandsOnTheFillOfABubbleWithItsEmojiDrawn();
    void aChipWeChoseTooStandsOnTheFillOfOurs();
    void chipsWrapWithinTheRoomTheyHave();
    void chipsUnderOursEndAtTheEndEdge();
    void chipsAreMirroredInARightToLeftInterface();
    void aPrivateEntrySaysSoWithTheLockInThePrivateColour();
};

void TestAirEntryNotes::cleanup()
{
    QGuiApplication::setLayoutDirection(Qt::LeftToRight);
}

void TestAirEntryNotes::chipsTakeALineOfTheirOwn()
{
    AirEntryNotes none(Air::EntryMarks{}, nullptr);
    QCOMPARE(none.measureWithin(400).width, 0.0);
    none.setWidth(400);
    QCOMPARE(none.boundingRect().height(), 0.0);

    AirEntryNotes chips(reacted({{writingHand, 1}}), nullptr);
    // They are there before they are laid out: the words under a photo ask (ChatLine).
    QVERIFY(chips.boundingRect().height() > 0);
    chips.setWidth(400);
    QCOMPARE(chips.boundingRect().height(), Space::s4 + chipHeight());

    // KHANDAQ (owner, 28.11.2026): "edited" stands before the time at the end of the entry, no
    // longer on a line of its own under the chips; the notes still say it.
    AirEntryNotes both(reacted({{writingHand, 1}}, true), nullptr);
    both.setWidth(400);
    QCOMPARE(both.boundingRect().height(), chips.boundingRect().height());
    AirEntryNotes edited(reacted({}, true), nullptr);
    edited.setWidth(400);
    QCOMPARE(edited.boundingRect().height(), 0.0);
    QCOMPARE(edited.getSpokenText(), AirStrings::text(AirStrings::Text::MessageEdited));

    // A reaction more is laid out again: the chips of ours end at the end edge. "Edited" alone
    // takes no room here.
    QVERIFY(chips.setNotes(reacted({{writingHand, 2}})));
    QVERIFY(!chips.setNotes(reacted({{writingHand, 2}})));
    QVERIFY(!chips.setNotes(reacted({{writingHand, 2}}, true)));
}

void TestAirEntryNotes::eachReactionIsAChipFromTheStartEdge()
{
    AirEntryNotes notes(reacted({{writingHand, 1}, {thumbsUp, 2}}), nullptr);
    notes.setWidth(400);
    const QVector<QRectF> plates = notes.plates();
    QCOMPARE(plates.size(), 2);
    QCOMPARE(plates.at(0).left(), 0.0);
    QCOMPARE(plates.at(0).top(), qreal(Space::s4));
    QCOMPARE(plates.at(0).height(), chipHeight());
    QCOMPARE(plates.at(1).left(), plates.at(0).right() + Space::s4);
    QCOMPARE(plates.at(1).top(), plates.at(0).top());
    // As wide as its chips, measured.
    QCOMPARE(notes.measureWithin(400).width, plates.at(1).right());
    // A chip holds its emoji between the paddings, and the count after a gap.
    QVERIFY2(plates.at(0).width() >= Space::s8 + Size::iconSmall + Space::s8, "the chip is narrower than its emoji");
    QVERIFY2(plates.at(1).width() > Space::s8 + Size::iconSmall + Space::s4 + Space::s8, "the count has no room");
}

void TestAirEntryNotes::aChipStandsOnTheFillOfABubbleWithItsEmojiDrawn()
{
    AirEntryNotes notes(reacted({{writingHand, 1}, {thumbsUp, 2}}), nullptr);
    const QImage image = painted(notes, 400);
    const QVector<QRectF> plates = notes.plates();
    QCOMPARE(plates.size(), 2);
    const AirStyle& air = AirStyle::instance();
    const QColor fill = air.color(Color::BubbleOther);
    const QColor ground = air.color(Color::Bg);
    const int middle = qRound(plates.at(0).center().y());

    // The plate, before the emoji and at its very edge: it has no line around it.
    QCOMPARE(image.pixelColor(qRound(plates.at(0).left()) + 5, middle).rgb(), fill.rgb());
    QCOMPARE(image.pixelColor(qRound(plates.at(0).left()) + 1, middle).rgb(), fill.rgb());
    // Between two chips the ground shows.
    const int between = qRound((plates.at(0).right() + plates.at(1).left()) / 2);
    QCOMPARE(image.pixelColor(between, middle).rgb(), ground.rgb());
    // Above the chips, the room under the text is the ground.
    QCOMPARE(image.pixelColor(qRound(plates.at(0).center().x()), 1).rgb(), ground.rgb());

    // The ✍️ the pack has no picture of is drawn in its place: the emoji font's colour glyph, or a
    // glyph in ink where the system has no colour font. Either way the plate is not left empty.
    const QRect emoji(qRound(plates.at(0).left()) + Space::s8, qRound(plates.at(0).top()) + 2,
                      Size::iconSmall, qRound(plates.at(0).height()) - 4);
    int drawn = 0;
    for (int y = emoji.top(); y <= emoji.bottom(); ++y) {
        for (int x = emoji.left(); x <= emoji.right(); ++x) {
            if (image.pixelColor(x, y).rgb() != fill.rgb()) {
                ++drawn;
            }
        }
    }
    QVERIFY2(drawn > 10, qPrintable(QStringLiteral("the emoji left its chip empty (%1 pixels)").arg(drawn)));
}

/** KHANDAQ (#102): the chip that holds our own reaction is on the fill of our bubbles. */
void TestAirEntryNotes::aChipWeChoseTooStandsOnTheFillOfOurs()
{
    Air::EntryMarks marks = reacted({{writingHand, 1}, {thumbsUp, 1}});
    marks.react(Air::ownReactionActor(), thumbsUp, true);
    AirEntryNotes notes(marks, nullptr);
    const QImage image = painted(notes, 400);
    const QVector<QRectF> plates = notes.plates();
    QCOMPARE(plates.size(), 2);
    const AirStyle& air = AirStyle::instance();
    const auto fillOf = [&image, &plates](int chip) {
        return image.pixelColor(qRound(plates.at(chip).left()) + 5,
                                qRound(plates.at(chip).center().y()));
    };
    QCOMPARE(fillOf(0).rgb(), air.color(Color::BubbleOther).rgb());
    QCOMPARE(fillOf(1).rgb(), air.color(Color::BubbleOwn).rgb());

    // Taken back, it is the others' again.
    marks.react(Air::ownReactionActor(), thumbsUp, false);
    QVERIFY(notes.setNotes(marks));
    const QImage after = painted(notes, 400);
    QCOMPARE(after.pixelColor(qRound(notes.plates().at(1).left()) + 5,
                              qRound(notes.plates().at(1).center().y()))
                 .rgb(),
             air.color(Color::BubbleOther).rgb());
}

/** KHANDAQ (#102): no chip is left out: they go on in rows 4 px apart, each from the start edge. */
void TestAirEntryNotes::chipsWrapWithinTheRoomTheyHave()
{
    const std::vector<std::pair<QString, int>> many = manyReactions();
    AirEntryNotes notes(reacted(many), nullptr);
    const qreal room = 120;
    const qreal width = notes.measureWithin(room).width;
    QVERIFY(width > 0 && width <= room);
    notes.setWidth(static_cast<float>(width));
    const QVector<QRectF> plates = notes.plates();
    QCOMPARE(plates.size(), static_cast<int>(many.size()));
    int rows = 1;
    qreal widest = plates.first().right();
    for (int i = 1; i < plates.size(); ++i) {
        if (plates.at(i).top() > plates.at(i - 1).top()) {
            ++rows;
            QCOMPARE(plates.at(i).top(), plates.at(i - 1).bottom() + Space::s4);
            QCOMPARE(plates.at(i).left(), 0.0);
            // It did not fit on the row before.
            QVERIFY(plates.at(i - 1).right() + Space::s4 + plates.at(i).width() > room);
        } else {
            QCOMPARE(plates.at(i).left(), plates.at(i - 1).right() + Space::s4);
        }
        widest = qMax(widest, plates.at(i).right());
    }
    QVERIFY2(rows > 1, "the chips do not wrap");
    QCOMPARE(width, widest);
    QCOMPARE(notes.boundingRect().size(),
             QSizeF(width, Space::s4 + rows * chipHeight() + (rows - 1) * Space::s4));

    // With more room they stand in fewer rows again.
    const qreal wider = notes.measureWithin(1000).width;
    QVERIFY(wider > width);
    notes.setWidth(static_cast<float>(wider));
    QCOMPARE(notes.boundingRect().height(), Space::s4 + chipHeight());
    QCOMPARE(notes.plates().last().right(), wider);
}

/** KHANDAQ (#102): under a bubble of ours every row ends at the end edge. */
void TestAirEntryNotes::chipsUnderOursEndAtTheEndEdge()
{
    AirEntryNotes notes(reacted(manyReactions()), nullptr);
    notes.setOwn(true);
    const qreal width = notes.measureWithin(120).width;
    notes.setWidth(static_cast<float>(width));
    const QVector<QRectF> plates = notes.plates();
    QVERIFY(plates.last().top() > plates.first().top());
    for (int i = 0; i < plates.size(); ++i) {
        const bool lastOfRow =
            i + 1 == plates.size() || plates.at(i + 1).top() > plates.at(i).top();
        QVERIFY(plates.at(i).left() >= 0);
        if (lastOfRow) {
            QCOMPARE(plates.at(i).right(), width);
        } else {
            QCOMPARE(plates.at(i + 1).left(), plates.at(i).right() + Space::s4);
        }
    }
}

/** In a language written from the right the first chip stands at the right edge. */
void TestAirEntryNotes::chipsAreMirroredInARightToLeftInterface()
{
    AirEntryNotes notes(reacted({{writingHand, 1}, {thumbsUp, 2}}), nullptr);
    const qreal width = notes.measureWithin(400).width;
    notes.setWidth(static_cast<float>(width));
    const QVector<QRectF> plates = notes.plates();
    QGuiApplication::setLayoutDirection(Qt::RightToLeft);
    const QVector<QRectF> mirrored = notes.plates();
    QCOMPARE(mirrored.size(), plates.size());
    for (int i = 0; i < plates.size(); ++i) {
        QCOMPARE(mirrored.at(i).right(), width - plates.at(i).left());
        QCOMPARE(mirrored.at(i).size(), plates.at(i).size());
    }
}

/**
 * KHANDAQ (26.11.2026): the first line of a private message in the feed of a group: the lock and
 * the note, both in the private colour, from the start edge, on at most two lines of the caption.
 */
void TestAirEntryNotes::aPrivateEntrySaysSoWithTheLockInThePrivateColour()
{
    const AirStyle& air = AirStyle::instance();
    const QString words = QStringLiteral("Privately to Maryam: other members don't see this");
    AirPrivateNote note(words);
    QCOMPARE(note.getText(), words);
    QCOMPARE(note.getSpokenText(), words);
    const int width = 600;
    note.setWidth(width);
    const qreal caption = air.lineHeight(AirTokens::TextRole::Caption);
    QCOMPARE(note.boundingRect().height(), qMax<qreal>(Size::iconSmall, caption));

    // Painted on the private ground: the lock at the start edge, then the words, in that colour.
    const QColor tint = air.color(Color::Private);
    const QColor ground = air.color(Color::PrivateSoft);
    const int height = static_cast<int>(std::ceil(note.boundingRect().height()));
    QImage image(width, height, QImage::Format_ARGB32_Premultiplied);
    image.fill(ground);
    QPainter painter(&image);
    note.paint(&painter, nullptr, nullptr);
    painter.end();
    const auto tinted = [&image, &tint](int fromX, int toX) {
        int count = 0;
        for (int y = 0; y < image.height(); ++y) {
            for (int x = fromX; x < toX; ++x) {
                const QColor pixel = image.pixelColor(x, y);
                const int distance = std::abs(pixel.red() - tint.red())
                                     + std::abs(pixel.green() - tint.green())
                                     + std::abs(pixel.blue() - tint.blue());
                count += distance < 90 ? 1 : 0;
            }
        }
        return count;
    };
    QVERIFY2(tinted(0, Size::iconSmall) > 0, "no lock at the start edge");
    QVERIFY2(tinted(Size::iconSmall + Space::s4, width) > 0, "no words after the lock");

    // Narrow, the words take two lines at most; with no room for them, nothing shows.
    note.setWidth(Size::iconSmall + Space::s4 + 90);
    QCOMPARE(note.boundingRect().height(), 2 * caption);
    note.setWidth(Size::iconSmall);
    QCOMPARE(note.boundingRect().height(), 0.0);
}

int main(int argc, char* argv[])
{
    // The chips need a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    // The Plex faces, as the app has them: the count and the line heights are theirs.
    AirStyle::installFonts();
    TestAirEntryNotes test;
    return QTest::qExec(&test, argc, argv);
}

#include "airentrynotes_test.moc"
