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

// KHANDAQ (calls audio, 30.11.2026): the threshold of the microphone (VoiceGate): a word goes
// whole, its quiet start and end too, and a pause does not.

#include "audio/src/backend/voicegate.h"

#include <QtTest/QtTest>

#include <vector>

namespace {
const double threshold = 0.05;
const double loud = 0.1;
const double soft = 0.02;

/** What the gate sends of levels: for each frame, the frames that go with it. */
std::vector<int> sent(VoiceGate& gate, const std::vector<double>& levels)
{
    std::vector<int> going;
    for (const double level : levels) {
        going.push_back(gate.frame(level, threshold));
    }
    return going;
}

std::vector<double> frames(int count, double level)
{
    return std::vector<double>(static_cast<size_t>(count), level);
}

std::vector<double> operator+(std::vector<double> first, const std::vector<double>& second)
{
    first.insert(first.end(), second.begin(), second.end());
    return first;
}
} // namespace

class TestVoiceGate : public QObject
{
    Q_OBJECT
private slots:
    void aWordGoesWithWhatCameBefore();
    void theEndOfAWordGoesForTheHangover();
    void aShortPauseKeepsTheGateOpen();
    void theLookbackIsNoLongerThanThePause();
    void aThresholdOfNothingSendsAll();
};

void TestVoiceGate::aWordGoesWithWhatCameBefore()
{
    // 1 s of silence, 3 soft frames (the start of the word, under the threshold), then the word:
    // the first loud frame sends the 5 frames before it, the soft ones among them, and itself.
    VoiceGate gate;
    const std::vector<int> going = sent(gate, frames(50, 0) + frames(3, soft) + frames(10, loud));
    for (size_t i = 0; i < 53; ++i) {
        QCOMPARE(going[i], 0);
    }
    QCOMPARE(going[53], 1 + VoiceGate::lookbackFrames);
    QCOMPARE(VoiceGate::lookbackFrames, 5);
    for (size_t i = 54; i < going.size(); ++i) {
        QCOMPARE(going[i], 1);
    }
}

void TestVoiceGate::theEndOfAWordGoesForTheHangover()
{
    // After the last loud frame the gate stays open 300 ms (15 frames), then closes.
    VoiceGate gate;
    const std::vector<int> going = sent(gate, frames(10, loud) + frames(40, soft));
    int after = 0;
    for (size_t i = 10; i < going.size(); ++i) {
        after += going[i];
    }
    QCOMPARE(VoiceGate::hangoverFrames, 15);
    QCOMPARE(after, VoiceGate::hangoverFrames);
    QCOMPARE(going[10 + VoiceGate::hangoverFrames - 1], 1);
    QCOMPARE(going[10 + VoiceGate::hangoverFrames], 0);
    QVERIFY(!gate.isOpen());
}

void TestVoiceGate::aShortPauseKeepsTheGateOpen()
{
    // A pause within a sentence shorter than the hangover sends on, and sends nothing twice.
    VoiceGate gate;
    const std::vector<int> going =
        sent(gate, frames(10, loud) + frames(10, 0) + frames(10, loud) + frames(30, 0));
    for (size_t i = 0; i < 30; ++i) {
        QCOMPARE(going[i], 1);
    }
}

void TestVoiceGate::theLookbackIsNoLongerThanThePause()
{
    // A word right after the hangover ran out: only the closed frames go first, not those sent.
    VoiceGate gate;
    const std::vector<int> going = sent(gate, frames(10, loud) + frames(17, 0) + frames(1, loud));
    QCOMPARE(going.back(), 1 + 2);
    QCOMPARE(gate.held(), 0);
}

void TestVoiceGate::aThresholdOfNothingSendsAll()
{
    // The slider at 0 (the default): every frame goes, silence too, as before.
    VoiceGate gate;
    for (int i = 0; i < 100; ++i) {
        QCOMPARE(gate.frame(i % 2 ? 0.0 : loud, 0.0), 1);
    }
}

QTEST_GUILESS_MAIN(TestVoiceGate)
#include "voicegate_test.moc"
