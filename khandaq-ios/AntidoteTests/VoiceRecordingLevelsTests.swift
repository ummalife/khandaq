// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 The live wave of a voice recording (redesign v2, C04) as plain values, by the rules of Android's (dsg-chat plan 5.11):
 a level of the recorder as the height of a bar, how many bars a width holds, the ring of the last bars, and a recorder
 that gives no level when it does not record.
 */
class VoiceRecordingLevelsTests: XCTestCase {
    private typealias Levels = VoiceRecordingLevels

    func testALevelIsLinearInDecibelsAboveTheFloor() {
        XCTAssertEqual(Levels.level(decibels: 0), 1)
        XCTAssertEqual(Levels.level(decibels: -25), 0.5, accuracy: 0.0001)
        XCTAssertEqual(Levels.level(decibels: -40), 0.2, accuracy: 0.0001)
        XCTAssertEqual(Levels.level(decibels: Levels.floorDecibels), 0)
        // Under the floor, and silence, are a flat bar; a reading over full scale is a full one.
        XCTAssertEqual(Levels.level(decibels: -80), 0)
        XCTAssertEqual(Levels.level(decibels: -160), 0)
        XCTAssertEqual(Levels.level(decibels: -.infinity), 0)
        XCTAssertEqual(Levels.level(decibels: 3), 1)
        XCTAssertEqual(Levels.level(decibels: .nan), 0)
    }

    func testAWidthHoldsBarsTwoWideTwoApart() {
        XCTAssertEqual(Levels.capacity(width: 2), 1)
        XCTAssertEqual(Levels.capacity(width: 5), 1)
        XCTAssertEqual(Levels.capacity(width: 6), 2)
        XCTAssertEqual(Levels.capacity(width: 100), 25)
        XCTAssertEqual(Levels.capacity(width: 101.5), 25)
        // No room, or a width that is not a number: no wave, the still dot stays.
        XCTAssertEqual(Levels.capacity(width: 0), 0)
        XCTAssertEqual(Levels.capacity(width: 1.5), 0)
        XCTAssertEqual(Levels.capacity(width: -10), 0)
        XCTAssertEqual(Levels.capacity(width: .nan), 0)
        XCTAssertEqual(Levels.capacity(width: .infinity), 0)
    }

    func testTheRingKeepsTheNewestAtTheTrailingEdge() {
        var ring = Levels.Ring(capacity: 3)
        XCTAssertEqual(ring.levels, [])
        ring.append(0.1)
        ring.append(0.2)
        ring.append(0.3)
        XCTAssertEqual(ring.levels, [0.1, 0.2, 0.3])
        ring.append(0.4)
        XCTAssertEqual(ring.levels, [0.2, 0.3, 0.4])
        // A level out of range is kept within 0...1; one that is not a number is flat.
        ring.append(1.7)
        ring.append(-0.5)
        ring.append(.nan)
        XCTAssertEqual(ring.levels, [1, 0, 0])
    }

    func testANewWidthKeepsTheNewestLevels() {
        var ring = Levels.Ring(capacity: 4)
        [0.1, 0.2, 0.3, 0.4].forEach { ring.append(Float($0)) }
        ring.resize(to: 2)
        XCTAssertEqual(ring.capacity, 2)
        XCTAssertEqual(ring.levels, [0.3, 0.4])
        ring.resize(to: 5)
        XCTAssertEqual(ring.levels, [0.3, 0.4])
        ring.append(0.5)
        XCTAssertEqual(ring.levels, [0.3, 0.4, 0.5])
        ring.resize(to: -1)
        XCTAssertEqual(ring.capacity, 0)
        XCTAssertEqual(ring.levels, [])
        // A ring with no room takes nothing.
        ring.append(0.9)
        XCTAssertEqual(ring.levels, [])
        ring.resize(to: 2)
        ring.append(0.6)
        ring.clear()
        XCTAssertEqual(ring.levels, [])
        XCTAssertEqual(ring.capacity, 2)
    }

    /// The bars stand 2 wide and 2 apart from the end edge, the newest last, each as tall as its level and centred, a
    /// flat one as tall as it is wide; from the left edge in a language written from the right.
    func testTheBarsStandFromTheEndEdge() {
        let size = CGSize(width: 30, height: 20)
        let bars = VoiceRecordingLevels.bars([0, 0.5, 1], in: size, rightToLeft: false)
        XCTAssertEqual(bars, [CGRect(x: 20, y: 9, width: 2, height: 2),
                              CGRect(x: 24, y: 5, width: 2, height: 10),
                              CGRect(x: 28, y: 0, width: 2, height: 20)])
        let mirrored = VoiceRecordingLevels.bars([0, 0.5, 1], in: size, rightToLeft: true)
        XCTAssertEqual(mirrored.map { $0.minX }, [8, 4, 0])
        XCTAssertEqual(mirrored.map { $0.height }, [2, 10, 20])
    }

    /// The wave takes as many bars as its width holds, keeps the newest as it narrows, says when it has no room for its
    /// fewest bars (the still dot stays then), adds nothing for a level that does not come, and is no VoiceOver element.
    func testTheWaveKeepsTheBarsItsWidthHolds() {
        let wave = VoiceRecordingWaveView(frame: CGRect(x: 0, y: 0, width: 62, height: 24))
        wave.layoutIfNeeded()
        XCTAssertEqual(wave.ring.capacity, 16)
        XCTAssertTrue(wave.hasRoom)
        XCTAssertFalse(wave.isAccessibilityElement)
        for step in 0..<20 {
            wave.add(Float(step) / 20)
        }
        wave.add(nil)
        XCTAssertEqual(wave.ring.levels.count, 16)
        XCTAssertEqual(wave.ring.levels.last ?? 0, 0.95, accuracy: 0.001)
        XCTAssertEqual(wave.barFrames.last?.maxX, 62)

        wave.frame.size.width = 26
        wave.layoutIfNeeded()
        XCTAssertEqual(wave.ring.capacity, 7)
        XCTAssertFalse(wave.hasRoom, "fewer than 8 bars draw a wave")
        XCTAssertEqual(wave.ring.levels.last ?? 0, 0.95, accuracy: 0.001)
        wave.clear()
        XCTAssertTrue(wave.ring.levels.isEmpty)
    }

    func testARecorderThatDoesNotRecordGivesNoLevel() {
        // No recording started: the wave stands still rather than drawing a flat bar.
        XCTAssertNil(GroupVoiceMessageRecorder().currentLevel())
    }
}
