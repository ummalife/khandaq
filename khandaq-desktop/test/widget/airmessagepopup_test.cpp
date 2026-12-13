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

// KHANDAQ (inbox #135, 04.12.2026): the menu of a message closes on a press beside its plates, in
// the room the reactions leave beside the narrower panel of actions or in the margins of the
// shadow, as on a press outside it, and runs nothing; a press on a plate between its buttons
// leaves it open. Both while the menu grows, its plates hidden behind the lens, and after.

#include "src/widget/air/airmessagepopup.h"

#include <QAbstractButton>
#include <QApplication>
#include <QIcon>
#include <QImage>
#include <QPixmap>
#include <QPointer>
#include <QSignalSpy>
#include <QWidget>
#include <QtTest/QtTest>

#include <algorithm>
#include <memory>

namespace {
/** The seven quick reactions, as the chats offer them. */
const QStringList sevenReactions{
    QStringLiteral("\U0001F44D"), QStringLiteral("❤️"), QStringLiteral("\U0001F602"),
    QStringLiteral("\U0001F62E"), QStringLiteral("\U0001F622"), QStringLiteral("\U0001F64F"),
    QStringLiteral("\U0001F525")};

/** What the menu did: the action that ran, or the emoji chosen. */
struct Outcome
{
    bool ran = false;
    QString reacted;
};

/** The plates of an open menu, by the buttons they hold: the reactions and the actions. */
struct Plates
{
    QWidget* reactions = nullptr;
    QWidget* actions = nullptr;
};

Plates platesOf(const AirMessagePopup& menu)
{
    Plates plates;
    const QVector<AirMessageMenuRow*> rows = menu.actionRows();
    if (!rows.isEmpty()) {
        plates.actions = rows.first()->parentWidget();
    }
    for (QAbstractButton* const button : menu.findChildren<QAbstractButton*>()) {
        if (button->parentWidget() != plates.actions) {
            plates.reactions = button->parentWidget();
        }
    }
    return plates;
}

/**
 * A press and a release at point of the menu, where the window would give them: to the widget
 * under it, which hands a press it does not take to its parent; to the menu where nothing shows.
 */
void click(AirMessagePopup& menu, const QPoint& point)
{
    QWidget* target = menu.childAt(point);
    if (!target) {
        target = &menu;
    }
    QTest::mouseClick(target, Qt::LeftButton, Qt::NoModifier, target->mapFrom(&menu, point));
}

/** A point of the menu beside the panel of actions and under the reactions, its plates hidden. */
QPoint besideThePanel(const QRect& reactions, const QRect& actions)
{
    const int y = actions.top() + actions.height() / 2;
    if (reactions.right() - actions.right() > 8) {
        return QPoint((actions.right() + reactions.right()) / 2, y);
    }
    return QPoint((reactions.left() + actions.left()) / 2, y);
}
} // namespace

class TestAirMessagePopup : public QObject
{
    Q_OBJECT
private slots:
    void init();
    void cleanup();
    void aPressBesideThePlatesClosesTheMenuAndRunsNothing_data();
    void aPressBesideThePlatesClosesTheMenuAndRunsNothing();
    void aPressOnAPlateBetweenItsButtonsLeavesTheMenuOpen();
    void aPressOutsideClosesTheMenuAsBefore();
    void noButtonOpensEveryReactionWithoutThem();
    void everyReactionTakesThePlaceOfTheMenu();
    void theArrowsMoveInTheListOfEveryReaction();
    void theReactionsStandAsTheirPictures();
    void theTimeLeftStandsUnderTheLineOfDelivery();

private:
    /**
     * A menu of the seven reactions over two short actions: the panel narrower than the plate.
     * KHANDAQ (parity MSG-07): every, when given, behind the button at the end of the seven.
     */
    QPointer<AirMessagePopup> open(Outcome& outcome, const QStringList& every = QStringList());
    /** Waits until the menu has grown and shows its plates. */
    static bool grown(const QPointer<AirMessagePopup>& menu);

    std::unique_ptr<QWidget> host;
};

void TestAirMessagePopup::init()
{
    host.reset(new QWidget);
    host->resize(640, 480);
    host->show();
    QVERIFY(QTest::qWaitForWindowExposed(host.get()));
}

void TestAirMessagePopup::cleanup()
{
    host.reset();
}

QPointer<AirMessagePopup> TestAirMessagePopup::open(Outcome& outcome, const QStringList& every)
{
    auto* const menu = new AirMessagePopup(host.get());
    menu->setReactions(sevenReactions, QString(),
                       [&outcome](const QString& emoji) { outcome.reacted = emoji; });
    menu->setEveryReaction(every);
    QVector<AirMessagePopup::Action> actions;
    actions.append(AirMessagePopup::Action(QStringLiteral("copy"), 0, QStringLiteral("Copy"),
                                           false, false, [&outcome] { outcome.ran = true; }));
    actions.append(AirMessagePopup::Action(QStringLiteral("trash"), 0, QStringLiteral("Delete"),
                                           true, false, [&outcome] { outcome.ran = true; }));
    menu->setActions(actions);
    menu->popup(host->mapToGlobal(QPoint(40, 40)));
    return QPointer<AirMessagePopup>(menu);
}

bool TestAirMessagePopup::grown(const QPointer<AirMessagePopup>& menu)
{
    for (int wait = 0; wait < 100 && menu; ++wait) {
        const Plates plates = platesOf(*menu);
        if (plates.actions && plates.actions->isVisible()) {
            return true;
        }
        QTest::qWait(20);
    }
    return false;
}

void TestAirMessagePopup::aPressBesideThePlatesClosesTheMenuAndRunsNothing_data()
{
    QTest::addColumn<QString>("where");
    QTest::addColumn<bool>("whileGrowing");
    for (const bool whileGrowing : {false, true}) {
        const QLatin1String when(whileGrowing ? "while it grows" : "grown");
        QTest::newRow(qPrintable(QStringLiteral("beside the panel, %1").arg(when)))
            << QStringLiteral("beside") << whileGrowing;
        QTest::newRow(qPrintable(QStringLiteral("shadow at the start, %1").arg(when)))
            << QStringLiteral("start") << whileGrowing;
        QTest::newRow(qPrintable(QStringLiteral("shadow at the foot, %1").arg(when)))
            << QStringLiteral("foot") << whileGrowing;
    }
}

void TestAirMessagePopup::aPressBesideThePlatesClosesTheMenuAndRunsNothing()
{
    QFETCH(QString, where);
    QFETCH(bool, whileGrowing);
    Outcome outcome;
    const QPointer<AirMessagePopup> menu = open(outcome);
    QVERIFY(menu);
    QSignalSpy closed(menu.data(), &AirMessagePopup::closed);
    if (!whileGrowing) {
        QVERIFY(grown(menu));
    }
    const Plates plates = platesOf(*menu);
    QVERIFY(plates.reactions);
    QVERIFY(plates.actions);
    const QRect reactions = plates.reactions->geometry();
    const QRect actions = plates.actions->geometry();
    // The plate of the reactions is wider than the panel of these actions: room beside it.
    QVERIFY2(reactions.width() > actions.width() + 16,
             qPrintable(QStringLiteral("reactions %1, actions %2")
                            .arg(reactions.width())
                            .arg(actions.width())));
    QPoint point;
    if (where == QLatin1String("beside")) {
        point = besideThePanel(reactions, actions);
    } else if (where == QLatin1String("start")) {
        point = QPoint(std::min(reactions.left(), actions.left()) / 2, actions.center().y());
    } else {
        point = QPoint(actions.center().x(), (actions.bottom() + menu->height()) / 2);
    }
    QVERIFY(menu->rect().contains(point));
    QVERIFY(!reactions.contains(point));
    QVERIFY(!actions.contains(point));

    click(*menu, point);
    QTRY_COMPARE(closed.count(), 1);
    QTRY_VERIFY(!menu);
    QVERIFY(!outcome.ran);
    QVERIFY(outcome.reacted.isEmpty());
}

void TestAirMessagePopup::aPressOnAPlateBetweenItsButtonsLeavesTheMenuOpen()
{
    for (const bool whileGrowing : {true, false}) {
        Outcome outcome;
        const QPointer<AirMessagePopup> menu = open(outcome);
        QVERIFY(menu);
        QSignalSpy closed(menu.data(), &AirMessagePopup::closed);
        if (!whileGrowing) {
            QVERIFY(grown(menu));
        }
        const Plates plates = platesOf(*menu);
        QVERIFY(plates.reactions);
        QVERIFY(plates.actions);
        const QRect reactions = plates.reactions->geometry();
        const QRect actions = plates.actions->geometry();
        const QList<QAbstractButton*> emoji =
            plates.reactions->findChildren<QAbstractButton*>(QString(), Qt::FindDirectChildrenOnly);
        QVERIFY(emoji.size() >= 2);
        const QRect first = emoji.at(0)->geometry();
        const QRect second = emoji.at(1)->geometry();
        const QVector<QPoint> points{
            // Between two emoji, and over them, in the padding of their plate.
            reactions.topLeft() + QPoint((first.right() + second.left()) / 2, first.center().y()),
            reactions.topLeft() + QPoint(first.center().x(), first.top() / 2),
            // The padding of the panel over its first row and under its last.
            QPoint(actions.center().x(), actions.top() + 2),
            QPoint(actions.center().x(), actions.bottom() - 2),
        };
        for (const QPoint& point : points) {
            QVERIFY(reactions.contains(point) || actions.contains(point));
            click(*menu, point);
            QTest::qWait(200);
            QVERIFY2(menu && menu->isVisible(),
                     qPrintable(QStringLiteral("closed by a press at %1,%2")
                                    .arg(point.x())
                                    .arg(point.y())));
        }
        QCOMPARE(closed.count(), 0);
        QVERIFY(!outcome.ran);
        QVERIFY(outcome.reacted.isEmpty());
        if (menu) {
            menu->close();
        }
        QTRY_VERIFY(!menu);
    }
}

void TestAirMessagePopup::aPressOutsideClosesTheMenuAsBefore()
{
    Outcome outcome;
    const QPointer<AirMessagePopup> menu = open(outcome);
    QVERIFY(menu);
    QVERIFY(grown(menu));
    QSignalSpy closed(menu.data(), &AirMessagePopup::closed);
    QTest::mouseClick(menu.data(), Qt::LeftButton, Qt::NoModifier, QPoint(-10, -10));
    QTRY_COMPARE(closed.count(), 1);
    QTRY_VERIFY(!menu);
    QVERIFY(!outcome.ran);
}

/** KHANDAQ (parity MSG-07): without every reaction there is no button for them. */
void TestAirMessagePopup::noButtonOpensEveryReactionWithoutThem()
{
    Outcome outcome;
    const QPointer<AirMessagePopup> menu = open(outcome);
    QVERIFY(grown(menu));
    QVERIFY(!menu->findChild<QAbstractButton*>(QStringLiteral("reactionMore")));
    menu->close();
}

namespace {
/** Thirty emoji, a list of every reaction of four rows. */
QStringList thirtyEmoji()
{
    QStringList emoji;
    for (uint point = 0x1F330; point < 0x1F330 + 30; ++point) {
        emoji.append(QString::fromUcs4(&point, 1));
    }
    return emoji;
}

QVector<QAbstractButton*> listed(const AirMessagePopup& menu)
{
    QVector<QAbstractButton*> buttons;
    if (QWidget* const list = menu.findChild<QWidget*>(QStringLiteral("reactionList"))) {
        for (QAbstractButton* const button : list->findChildren<QAbstractButton*>()) {
            buttons.append(button);
        }
    }
    return buttons;
}
} // namespace

/**
 * KHANDAQ (parity MSG-07, B2 on iOS): the button at the end of the seven opens every reaction in
 * the place of the seven and the actions, one surface at a time; one chosen there is the reaction
 * and the menu closes, nothing else running.
 */
void TestAirMessagePopup::everyReactionTakesThePlaceOfTheMenu()
{
    Outcome outcome;
    const QStringList every = thirtyEmoji();
    const QPointer<AirMessagePopup> menu = open(outcome, every);
    QVERIFY(grown(menu));
    const Plates plates = platesOf(*menu);
    auto* const more = menu->findChild<QAbstractButton*>(QStringLiteral("reactionMore"));
    QVERIFY(more);
    QCOMPARE(more->parentWidget(), plates.reactions);
    QVERIFY(!more->accessibleName().isEmpty());
    more->click();
    QWidget* const list = menu->findChild<QWidget*>(QStringLiteral("reactionList"));
    QVERIFY(list);
    QTRY_VERIFY(list->isVisible());
    QVERIFY(!plates.reactions->isVisible());
    QVERIFY(!plates.actions->isVisible());
    const QVector<QAbstractButton*> buttons = listed(*menu);
    QCOMPARE(buttons.size(), every.size());
    QStringList texts;
    for (const QAbstractButton* const button : buttons) {
        texts.append(button->text());
    }
    QCOMPARE(texts, every);
    // The whole list stands inside the popup.
    QVERIFY(menu->rect().contains(list->geometry()));
    buttons.at(10)->click();
    QTRY_VERIFY(!menu);
    QCOMPARE(outcome.reacted, every.at(10));
    QVERIFY(!outcome.ran);
}

/** Down goes a row, Right one on, Enter takes it; Escape closes it all. */
void TestAirMessagePopup::theArrowsMoveInTheListOfEveryReaction()
{
    Outcome outcome;
    const QStringList every = thirtyEmoji();
    QPointer<AirMessagePopup> menu = open(outcome, every);
    QVERIFY(grown(menu));
    auto* more = menu->findChild<QAbstractButton*>(QStringLiteral("reactionMore"));
    QVERIFY(more);
    more->click();
    const QVector<QAbstractButton*> buttons = listed(*menu);
    QVERIFY(!buttons.isEmpty());
    QTRY_COMPARE(menu->focusWidget(), static_cast<QWidget*>(buttons.first()));
    QTest::keyClick(menu, Qt::Key_Down);
    QTest::keyClick(menu, Qt::Key_Right);
    QCOMPARE(menu->focusWidget(), static_cast<QWidget*>(buttons.at(9)));
    QTest::keyClick(menu, Qt::Key_Return);
    QTRY_VERIFY(!menu);
    QCOMPARE(outcome.reacted, every.at(9));

    Outcome closed;
    menu = open(closed, every);
    QVERIFY(grown(menu));
    more = menu->findChild<QAbstractButton*>(QStringLiteral("reactionMore"));
    QVERIFY(more);
    more->click();
    QTest::keyClick(menu, Qt::Key_Escape);
    QTRY_VERIFY(!menu);
    QVERIFY(closed.reacted.isEmpty());
    QVERIFY(!closed.ran);
}

namespace {
/** A picture of one colour, what the pack would give for an emoji. */
QIcon plainPicture(const QColor& colour)
{
    QPixmap pixmap(64, 64);
    pixmap.fill(colour);
    return QIcon(pixmap);
}

/** The colour the button shows at its middle. */
QColor middleOf(QAbstractButton* button)
{
    const QImage shot = button->grab().toImage();
    return shot.pixelColor(shot.width() / 2, shot.height() / 2);
}

QAbstractButton* buttonSaying(QWidget* within, const QString& emoji)
{
    for (QAbstractButton* const button : within->findChildren<QAbstractButton*>()) {
        if (button->text() == emoji) {
            return button;
        }
    }
    return nullptr;
}
} // namespace

/**
 * KHANDAQ (parity MSG-07): the reactions over the menu and the list of every one stand as the
 * pictures they are given, as the chips under messages do; an emoji with none is written.
 */
void TestAirMessagePopup::theReactionsStandAsTheirPictures()
{
    Outcome outcome;
    const QString thumb = sevenReactions.first();
    const QStringList every = thirtyEmoji();
    auto* const menu = new AirMessagePopup(host.get());
    const QPointer<AirMessagePopup> held(menu);
    menu->setReactions(sevenReactions, QString(),
                       [&outcome](const QString& emoji) { outcome.reacted = emoji; });
    menu->setEveryReaction(every);
    menu->setEmojiPictures([&thumb, &every](const QString& emoji) {
        return emoji == thumb || emoji == every.at(3) ? plainPicture(Qt::red) : QIcon();
    });
    QVector<AirMessagePopup::Action> actions;
    actions.append(AirMessagePopup::Action(QStringLiteral("copy"), 0, QStringLiteral("Copy"), false,
                                           false, [&outcome] { outcome.ran = true; }));
    menu->setActions(actions);
    menu->popup(host->mapToGlobal(QPoint(40, 40)));
    QVERIFY(grown(held));
    QAbstractButton* const pictured = buttonSaying(menu, thumb);
    QAbstractButton* const written = buttonSaying(menu, sevenReactions.at(2));
    QVERIFY(pictured && written);
    QVERIFY(!pictured->icon().isNull());
    QVERIFY(written->icon().isNull());
    QCOMPARE(middleOf(pictured), QColor(Qt::red));
    QVERIFY(middleOf(written) != QColor(Qt::red));

    auto* const more = menu->findChild<QAbstractButton*>(QStringLiteral("reactionMore"));
    QVERIFY(more);
    more->click();
    QWidget* const list = menu->findChild<QWidget*>(QStringLiteral("reactionList"));
    QVERIFY(list);
    QTRY_VERIFY(list->isVisible());
    QAbstractButton* const listed = buttonSaying(list, every.at(3));
    QVERIFY(listed);
    QCOMPARE(middleOf(listed), QColor(Qt::red));
    QVERIFY(middleOf(buttonSaying(list, every.at(4))) != QColor(Qt::red));
    menu->close();
    QTRY_VERIFY(!held);
}

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 9, rule 4): the time left before a message is
 * auto-deleted is a line of its own under the line of delivery, or alone where there is none.
 */
void TestAirMessagePopup::theTimeLeftStandsUnderTheLineOfDelivery()
{
    for (const bool delivery : {true, false}) {
        auto* const menu = new AirMessagePopup(host.get());
        QVector<AirMessagePopup::Action> actions;
        actions.append(AirMessagePopup::Action(QStringLiteral("copy"), 0, QStringLiteral("Copy"), false, false,
                                               [] {}));
        menu->setActions(actions);
        if (delivery) {
            menu->setFooter(QStringLiteral("check-double"), QStringLiteral("delivered at 15:32"));
        }
        menu->setExpiry(QStringLiteral("clock"), QStringLiteral("Deletes in 6 days"));
        menu->popup(host->mapToGlobal(QPoint(40, 40)));
        const QPointer<AirMessagePopup> shown(menu);
        QVERIFY(grown(shown));
        const QWidget* const expiry = menu->findChild<QWidget*>(QStringLiteral("messageMenuExpiry"));
        QVERIFY(expiry != nullptr);
        QCOMPARE(expiry->accessibleName(), QStringLiteral("Deletes in 6 days"));
        if (delivery) {
            const QWidget* footer = nullptr;
            for (const QWidget* const line : menu->findChildren<QWidget*>()) {
                if (line->accessibleName() == QStringLiteral("delivered at 15:32")) {
                    footer = line;
                }
            }
            QVERIFY(footer != nullptr);
            QVERIFY(expiry->mapTo(menu, QPoint()).y() > footer->mapTo(menu, QPoint()).y());
        }
        delete menu;
    }
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    TestAirMessagePopup test;
    return QTest::qExec(&test, argc, argv);
}

#include "airmessagepopup_test.moc"
