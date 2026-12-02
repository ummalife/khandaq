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

// KHANDAQ (UX-1, 02.12.2026): Ctrl+P held is talk in a voice call of an old group; the repeat of
// the held key changes nothing, and the mic is as it was once the keys are let go.

#include "src/widget/air/airpushtotalk.h"

#include <QKeyEvent>
#include <QtTest/QtTest>

namespace {
using Mic = AirPushToTalk::Mic;

QKeyEvent down(int key, Qt::KeyboardModifiers modifiers, bool repeat = false)
{
    return QKeyEvent(QEvent::KeyPress, key, modifiers, QString(), repeat);
}

QKeyEvent up(int key, Qt::KeyboardModifiers modifiers, bool repeat = false)
{
    return QKeyEvent(QEvent::KeyRelease, key, modifiers, QString(), repeat);
}

/** A press of Ctrl+P as the form passes it on: a start, then talk starts. */
Mic pressCtrlP(AirPushToTalk& talk, bool muted)
{
    const QKeyEvent ctrlP = down(Qt::Key_P, Qt::ControlModifier);
    if (!talk.isStart(ctrlP)) {
        return Mic::Keep;
    }
    return talk.start(muted);
}
} // namespace

class TestAirPushToTalk : public QObject
{
    Q_OBJECT
private slots:
    void aHeldKeyTurnsTheMicOnOnceAndItsRepeatChangesNothing();
    void aMicAlreadyOnStaysOnWhileTheKeysAreHeld();
    void lettingGoOfEitherKeyEndsItInEitherOrder();
    void onlyCtrlPGoingDownStartsIt();
    void keysGoneElsewhereEndIt();
};

void TestAirPushToTalk::aHeldKeyTurnsTheMicOnOnceAndItsRepeatChangesNothing()
{
    AirPushToTalk talk;
    QCOMPARE(pressCtrlP(talk, true), Mic::On);
    QVERIFY(talk.held());
    // Windows and macOS repeat the press of a held key; X11 a release and a press, both marked as
    // a repeat. Before UX-1 each of them turned the mic over.
    for (int repeat = 0; repeat < 30; ++repeat) {
        const QKeyEvent releaseRepeat = up(Qt::Key_P, Qt::ControlModifier, true);
        QCOMPARE(talk.release(releaseRepeat), Mic::Keep);
        const QKeyEvent pressRepeat = down(Qt::Key_P, Qt::ControlModifier, true);
        QVERIFY(!talk.isStart(pressRepeat));
        QVERIFY(talk.held());
    }
    const QKeyEvent letGo = up(Qt::Key_P, Qt::ControlModifier);
    QCOMPARE(talk.release(letGo), Mic::Off);
    QVERIFY(!talk.held());
    // Ended, a release more changes nothing.
    QCOMPARE(talk.release(letGo), Mic::Keep);
}

void TestAirPushToTalk::aMicAlreadyOnStaysOnWhileTheKeysAreHeld()
{
    AirPushToTalk talk;
    // It went off while the keys were held: talk that silenced.
    QCOMPARE(pressCtrlP(talk, false), Mic::Keep);
    QVERIFY(talk.held());
    const QKeyEvent letGo = up(Qt::Key_P, Qt::ControlModifier);
    QCOMPARE(talk.release(letGo), Mic::Keep);
    QVERIFY(!talk.held());
}

void TestAirPushToTalk::lettingGoOfEitherKeyEndsItInEitherOrder()
{
    AirPushToTalk talk;
    // Ctrl first: P then comes up with no Ctrl, which the old code did not take for the end, so
    // the mic stayed on.
    QCOMPARE(pressCtrlP(talk, true), Mic::On);
    const QKeyEvent ctrlUp = up(Qt::Key_Control, Qt::NoModifier);
    QCOMPARE(talk.release(ctrlUp), Mic::Off);
    const QKeyEvent pUp = up(Qt::Key_P, Qt::NoModifier);
    QCOMPARE(talk.release(pUp), Mic::Keep);

    // P first, Ctrl still held; P again talks again, and Ctrl then ends it.
    QCOMPARE(pressCtrlP(talk, true), Mic::On);
    const QKeyEvent pUpUnderCtrl = up(Qt::Key_P, Qt::ControlModifier);
    QCOMPARE(talk.release(pUpUnderCtrl), Mic::Off);
    QCOMPARE(pressCtrlP(talk, true), Mic::On);
    QCOMPARE(talk.release(ctrlUp), Mic::Off);
    QVERIFY(!talk.held());

    // Another key that comes up meanwhile does not end it.
    QCOMPARE(pressCtrlP(talk, true), Mic::On);
    const QKeyEvent shiftUp = up(Qt::Key_Shift, Qt::ControlModifier);
    QCOMPARE(talk.release(shiftUp), Mic::Keep);
    QVERIFY(talk.held());
}

void TestAirPushToTalk::onlyCtrlPGoingDownStartsIt()
{
    AirPushToTalk talk;
    const QKeyEvent p = down(Qt::Key_P, Qt::NoModifier);
    QVERIFY(!talk.isStart(p));
    const QKeyEvent ctrlO = down(Qt::Key_O, Qt::ControlModifier);
    QVERIFY(!talk.isStart(ctrlO));
    // Meta is Ctrl on macOS, where Ctrl+P is Command+P.
    const QKeyEvent metaP = down(Qt::Key_P, Qt::MetaModifier);
    QVERIFY(!talk.isStart(metaP));
    // A key already held when the conversation got the keys repeats: that is no start.
    const QKeyEvent repeat = down(Qt::Key_P, Qt::ControlModifier, true);
    QVERIFY(!talk.isStart(repeat));
    // Another modifier with Ctrl, as before.
    const QKeyEvent ctrlShiftP = down(Qt::Key_P, Qt::ControlModifier | Qt::ShiftModifier);
    QVERIFY(talk.isStart(ctrlShiftP));
    QCOMPARE(talk.start(true), Mic::On);
    // While held, a press is no start, and talk does not start twice.
    QVERIFY(!talk.isStart(ctrlShiftP));
    QCOMPARE(talk.start(false), Mic::Keep);
    // What was there before the first start comes back.
    QCOMPARE(talk.stop(), Mic::Off);
}

void TestAirPushToTalk::keysGoneElsewhereEndIt()
{
    AirPushToTalk talk;
    QCOMPARE(talk.stop(), Mic::Keep);
    QCOMPARE(pressCtrlP(talk, true), Mic::On);
    // The conversation hidden, the focus elsewhere: the release will not come back here.
    QCOMPARE(talk.stop(), Mic::Off);
    QVERIFY(!talk.held());
    QCOMPARE(talk.stop(), Mic::Keep);
    // The release that went elsewhere, if it comes after all, changes nothing.
    const QKeyEvent letGo = up(Qt::Key_P, Qt::ControlModifier);
    QCOMPARE(talk.release(letGo), Mic::Keep);
}

QTEST_GUILESS_MAIN(TestAirPushToTalk)
#include "airpushtotalk_test.moc"
