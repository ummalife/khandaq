// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (iOS return to the network, docs/NETWORK.md rule 68): the app keeps running after it leaves the screen as
 long as iOS gives it. Each departure has a background task of its own, and only that task ends: on the return, when
 iOS says its time is up, or 3 s before the time iOS gives runs out; 25 s after the departure when iOS names no time a
 task gets. On a stand-in for iOS whose clock is the test's.
 */
final class BackgroundStayTests: XCTestCase {
    /// Away 10 s, back, and away again 10 s later: the first departure's 25 s used to end the task of the second when
    /// they ran out, 5 s after the app left, and iOS suspended it then. Whether iOS gives 29 s or names no time.
    func testTheTimeOfAnEarlierDepartureDoesNotEndTheTaskOfALaterOne() {
        for (gives, endsAt) in [(29.0, 46.0), (Double.greatestFiniteMagnitude, 45.0)] {
            let ios = StandInIOS()
            let stay = BackgroundStay(system: ios.system)

            ios.gives(gives)
            stay.left()
            ios.run(until: 10)
            stay.came()
            XCTAssertEqual(ios.running, [], "\(gives): the return ends the task")
            ios.run(until: 20)
            ios.gives(gives)
            stay.left()
            ios.run(until: 30)
            XCTAssertEqual(ios.running, [2], "\(gives): the time of the first departure ended the task of the second")
            ios.run(until: endsAt - 0.1)
            XCTAssertEqual(ios.running, [2], "\(gives)")
            ios.run(until: endsAt + 0.1)
            XCTAssertEqual(ios.running, [], "\(gives): the task of the second departure ends at its own time")
            XCTAssertEqual(ios.ended, [1, 2], "\(gives)")
        }
    }

    /// iOS gives 29.5 s, or 180 s: the task ends 3 s before they run out, not at 25 s.
    func testATaskEndsThreeSecondsBeforeTheTimeIOSGivesRunsOut() {
        for (gives, endsAt) in [(29.5, 26.5), (180.0, 177.0)] {
            let ios = StandInIOS()
            let stay = BackgroundStay(system: ios.system)

            ios.gives(gives)
            stay.left()
            ios.run(until: endsAt - 0.1)
            XCTAssertEqual(ios.running, [1], "\(gives): the task ended before \(endsAt) s")
            ios.run(until: endsAt + 0.1)
            XCTAssertEqual(ios.running, [], "\(gives): the task ran into the last 3 s")
        }
    }

    /// iOS names a time no task gets, as it does in front: the task ends after 25 s, as it always did.
    func testWithNoTimeOfATaskTheTaskEndsAfterTwentyFiveSeconds() {
        for gives in [Double.greatestFiniteMagnitude, Double.infinity, 1_000] {
            let ios = StandInIOS()
            let stay = BackgroundStay(system: ios.system)

            ios.gives(gives)
            stay.left()
            ios.run(until: 24.9)
            XCTAssertEqual(ios.running, [1], "\(gives)")
            ios.run(until: 25.1)
            XCTAssertEqual(ios.running, [], "\(gives)")
        }
    }

    /// iOS says the time is up: the task ends at once, and nothing ends it again, its own time or the return.
    func testATaskEndsOnceWhenIOSSaysItsTimeIsUp() {
        let ios = StandInIOS()
        let stay = BackgroundStay(system: ios.system)

        ios.gives(29)
        stay.left()
        ios.run(until: 5)
        ios.expire(1)
        XCTAssertEqual(ios.running, [])
        ios.run(until: 60)
        stay.came()
        XCTAssertEqual(ios.ended, [1], "a task ends once, and nothing else is ended")
    }

    /// Away twice with no return between: the second departure begins its own task before it ends the first, and its
    /// task ends at its own time, in what is left of the time iOS gave.
    func testASecondDepartureEndsTheTaskOfTheFirstAndKeepsItsOwn() {
        let ios = StandInIOS()
        let stay = BackgroundStay(system: ios.system)

        ios.gives(29)
        stay.left()
        ios.run(until: 5)
        stay.left()
        XCTAssertEqual(ios.running, [2], "the task of the first departure still runs")
        XCTAssertEqual(ios.log, ["begin 1", "begin 2", "end 1"],
                       "the second departure begins its own task, then ends the first")
        ios.run(until: 29)
        XCTAssertEqual(ios.running, [2], "the time of the first departure ended the task of the second")
        ios.run(until: 31)
        XCTAssertEqual(ios.running, [])
        XCTAssertEqual(ios.ended, [1, 2])
    }

    /// The return ends the task of the departure, once.
    func testTheReturnEndsTheTask() {
        let ios = StandInIOS()
        let stay = BackgroundStay(system: ios.system)

        ios.gives(29)
        stay.left()
        ios.run(until: 3)
        stay.came()
        XCTAssertEqual(ios.running, [])
        ios.run(until: 60)
        XCTAssertEqual(ios.ended.filter { $0 == 1 }.count, 1)
    }

    /// Back in the last seconds of a departure and away again at once: the end set for the task of the first
    /// departure does not end the task of the second.
    func testTheEndSetForAnEarlierTaskDoesNotEndALaterOne() {
        let ios = StandInIOS()
        let stay = BackgroundStay(system: ios.system)

        ios.gives(29)
        stay.left()
        ios.run(until: 25.5)
        stay.came()
        ios.gives(29)
        stay.left()
        ios.run(until: 27)
        XCTAssertEqual(ios.running, [2], "the end set for the first task ended the second")
        ios.run(until: 51.4)
        XCTAssertEqual(ios.running, [2])
        ios.run(until: 51.6)
        XCTAssertEqual(ios.running, [])
        XCTAssertEqual(ios.ended, [1, 2])
    }
}

/// iOS as the stay sees it, on the test's clock: tasks numbered from 1 as they begin, the time it gives the app in the
/// background, and blocks run when their time comes.
private final class StandInIOS {
    /// The tasks running, in the order they began.
    private(set) var running: [Int] = []
    /// Every task the stay ended, in order, those it did not hold among them.
    private(set) var ended: [Int] = []
    /// What the stay asked, in order: "begin <task>" and "end <task>".
    private(set) var log: [String] = []
    /// The time iOS still gives the app in the background; it runs down with the clock. In front: no limit.
    private var remaining = TimeInterval.greatestFiniteMagnitude
    private var now: TimeInterval = 0
    private var tasks = 0
    private var expiries: [Int: () -> Void] = [:]
    /// The blocks waiting for their time, in the order they were given.
    private var waiting: [(at: TimeInterval, block: () -> Void)] = []

    var system: BackgroundStay.System {
        return BackgroundStay.System(begin: { [unowned self] expired in
            self.tasks += 1
            self.running.append(self.tasks)
            self.log.append("begin \(self.tasks)")
            self.expiries[self.tasks] = expired
            return self.tasks
        }, end: { [unowned self] task in
            self.ended.append(task)
            self.log.append("end \(task)")
            self.running = self.running.filter { $0 != task }
            self.expiries[task] = nil
        }, remaining: { [unowned self] in
            self.remaining
        }, after: { [unowned self] delay, block in
            self.waiting.append((at: self.now + delay, block: block))
        })
    }

    /// The app leaves the screen: iOS gives it `seconds` in the background from now.
    func gives(_ seconds: TimeInterval) {
        remaining = seconds
    }

    /// The clock goes to `time`, and each block whose time comes runs then, the earliest first.
    func run(until time: TimeInterval) {
        while let next = waiting.enumerated().filter({ $0.element.at <= time })
                .min(by: { $0.element.at < $1.element.at }) {
            waiting.remove(at: next.offset)
            pass(to: next.element.at)
            next.element.block()
        }
        pass(to: time)
    }

    /// iOS says the time of `task` is up.
    func expire(_ task: Int) {
        expiries[task]?()
    }

    private func pass(to time: TimeInterval) {
        remaining = max(0, remaining - (time - now))
        now = time
    }
}
