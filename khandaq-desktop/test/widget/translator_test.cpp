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

#include "src/widget/translator.h"
#include "test/widget/deadlockwatch.h"

#include <QApplication>
#include <QStringList>
#include <QtTest/QtTest>

#include <chrono>

/**
 * KHANDAQ (09.12.2026): a change of language calls the handlers of every screen, and a handler may
 * make or remove what has handlers of its own. The tray of a chat did: ChatForm::retranslateUi
 * rebuilt the rows of the messages on their way, and each new row registered its handler. Done
 * under the lock that translate() held, it locked that lock again, and the window froze for good
 * (en to ar or fa with a message in transit). A handler may now register and unregister handlers,
 * its own included, and change the language again; one that is unregistered during a pass is not
 * called after that, and one registered during a pass waits for the next.
 */
namespace {
/** Well past a pass over a few handlers: only a deadlock takes this long. */
constexpr std::chrono::milliseconds passLimit{5000};

/** The owners of the test's handlers: only their addresses count. */
int first;
int second;
int third;
int made;
} // namespace

class TestTranslator : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void cleanup();

    void handlersRunOnceInTheirOrderInTheNewLanguage();
    void aHandlerMayRegisterAnotherAndUnregisterItself();
    void aHandlerUnregisteredDuringAPassIsNotCalled();
    void aHandlerRegisteredAgainForTheSameOwnerWaitsForTheNextPass();
    void aHandlerMayChangeTheLanguageAgain();

private:
    /** translate() under a watch: a failure, not a hang, when it never returns. */
    static void translate(const QString& language);
};

void TestTranslator::initTestCase()
{
    Q_INIT_RESOURCE(translations);
}

void TestTranslator::cleanup()
{
    for (void* const owner : {static_cast<void*>(&first), static_cast<void*>(&second),
                              static_cast<void*>(&third), static_cast<void*>(&made)}) {
        Translator::unregister(owner);
    }
    translate(QStringLiteral("en"));
}

void TestTranslator::translate(const QString& language)
{
    const DeadlockWatch watch("Translator::translate(" + language.toStdString() + ")", passLimit);
    Translator::translate(language);
}

void TestTranslator::handlersRunOnceInTheirOrderInTheNewLanguage()
{
    QStringList called;
    const auto handler = [&called](const QString& name) {
        return [&called, name] {
            // The language, its digits and its direction are in force before any handler runs.
            const bool rightToLeft = QApplication::layoutDirection() == Qt::RightToLeft;
            called.append(name + QLatin1Char(' ') + Translator::locale().name()
                          + (rightToLeft ? QStringLiteral(" rtl") : QStringLiteral(" ltr")));
        };
    };
    Translator::registerHandler(handler(QStringLiteral("first")), &first);
    Translator::registerHandler(handler(QStringLiteral("second")), &second);
    Translator::registerHandler(handler(QStringLiteral("third")), &third);

    translate(QStringLiteral("ar"));
    QCOMPARE(called,
             (QStringList{QStringLiteral("first ar_EG rtl"), QStringLiteral("second ar_EG rtl"),
                          QStringLiteral("third ar_EG rtl")}));
    called.clear();
    translate(QStringLiteral("ru"));
    QCOMPARE(called,
             (QStringList{QStringLiteral("first ru_RU ltr"), QStringLiteral("second ru_RU ltr"),
                          QStringLiteral("third ru_RU ltr")}));
}

/**
 * What the tray did: a handler makes something that registers its own handler, and goes itself.
 * It used to lock the lock translate() held, and the pass never returned.
 */
void TestTranslator::aHandlerMayRegisterAnotherAndUnregisterItself()
{
    int firstCalls = 0;
    int madeCalls = 0;
    QString madeIn;
    Translator::registerHandler(
        [&] {
            ++firstCalls;
            // What a constructor does: its words in the language in force, then its handler.
            madeIn = Translator::locale().name();
            Translator::registerHandler([&madeCalls] { ++madeCalls; }, &made);
            Translator::unregister(&first);
        },
        &first);

    translate(QStringLiteral("ar"));
    QCOMPARE(firstCalls, 1);
    QCOMPARE(madeIn, QStringLiteral("ar_EG"));
    // Made during the pass, in its language: the pass does not call it again.
    QCOMPARE(madeCalls, 0);

    translate(QStringLiteral("fa"));
    QCOMPARE(firstCalls, 1);
    QCOMPARE(madeCalls, 1);
}

/**
 * A handler that removes what comes after it in the pass (a row deleted by the rebuild of its
 * list): the removed one's handler is not called, as its owner may be gone.
 */
void TestTranslator::aHandlerUnregisteredDuringAPassIsNotCalled()
{
    QStringList called;
    Translator::registerHandler(
        [&called] {
            called.append(QStringLiteral("first"));
            Translator::unregister(&third);
        },
        &first);
    Translator::registerHandler([&called] { called.append(QStringLiteral("second")); }, &second);
    Translator::registerHandler([&called] { called.append(QStringLiteral("third")); }, &third);

    translate(QStringLiteral("fa"));
    QCOMPARE(called, (QStringList{QStringLiteral("first"), QStringLiteral("second")}));
    called.clear();
    translate(QStringLiteral("ar"));
    QCOMPARE(called, (QStringList{QStringLiteral("first"), QStringLiteral("second")}));
}

/**
 * An owner removed and another made at the same address during the pass, as the allocator may
 * give it: the handler of the removed one is not called, and the new one waits for the next pass.
 * The owner alone does not tell them apart.
 */
void TestTranslator::aHandlerRegisteredAgainForTheSameOwnerWaitsForTheNextPass()
{
    QStringList called;
    bool remade = false;
    Translator::registerHandler(
        [&called, &remade] {
            called.append(QStringLiteral("first"));
            if (!remade) {
                remade = true;
                Translator::unregister(&third);
                Translator::registerHandler(
                    [&called] { called.append(QStringLiteral("new third")); }, &third);
            }
        },
        &first);
    Translator::registerHandler([&called] { called.append(QStringLiteral("old third")); }, &third);

    translate(QStringLiteral("ar"));
    QCOMPARE(called, QStringList{QStringLiteral("first")});
    called.clear();
    translate(QStringLiteral("ru"));
    QCOMPARE(called, (QStringList{QStringLiteral("first"), QStringLiteral("new third")}));
}

/** A handler that changes the language again: the inner pass runs, and the last language holds. */
void TestTranslator::aHandlerMayChangeTheLanguageAgain()
{
    QStringList seen;
    Translator::registerHandler(
        [&seen] {
            seen.append(Translator::locale().name());
            if (Translator::locale().language() == QLocale::Arabic) {
                Translator::translate(QStringLiteral("fa"));
            }
        },
        &first);

    translate(QStringLiteral("ar"));
    QCOMPARE(seen, (QStringList{QStringLiteral("ar_EG"), QStringLiteral("fa_IR")}));
    QCOMPARE(Translator::locale().name(), QStringLiteral("fa_IR"));
    QCOMPARE(QApplication::layoutDirection(), Qt::RightToLeft);
}

int main(int argc, char* argv[])
{
    // The application needs a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    TestTranslator test;
    return QTest::qExec(&test, argc, argv);
}

#include "translator_test.moc"
