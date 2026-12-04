// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 16, stage 4): the font settings against the "type" vectors every client reads
/// (tools/appearance/theme_vectors.json, from derive.TypeScale).
final class KQTypeScaleTests: XCTestCase {
    private func type() throws -> [String: Any] {
        let vectors = try AppearanceCascadeTests.json("tools/appearance/theme_vectors.json")
        return try XCTUnwrap(vectors["type"] as? [String: Any], "no \"type\" in theme_vectors.json")
    }

    private func factor(_ setting: Any?, _ kind: KQTypeScale.Kind) throws -> CGFloat {
        let names = ["xs", "s", "m", "l", "xl"]
        if let name = setting as? String {
            return KQTypeScale.preset(try XCTUnwrap(names.firstIndex(of: name), name))
        }
        let number = try XCTUnwrap(setting as? Double)
        return KQTypeScale.size(CGFloat(number), kind)
    }

    private func number(_ item: [String: Any], _ key: String) throws -> CGFloat {
        return CGFloat(try XCTUnwrap(item[key] as? Double, key))
    }

    func testSizesAreThoseOfTheVectors() throws {
        let type = try self.type()
        let message = try XCTUnwrap(type["message_size"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(message.count, 18)
        for item in message {
            XCTAssertEqual(try factor(item["setting"], .message), try number(item, "factor"), "\(item)")
        }
        for item in try XCTUnwrap(type["interface_size"] as? [[String: Any]]) {
            XCTAssertEqual(try factor(item["setting"], .interface), try number(item, "factor"), "\(item)")
        }
        XCTAssertEqual(KQTypeScale.presetIndex(0.9375), 1)
        XCTAssertNil(KQTypeScale.presetIndex(1.05))
    }

    func testPointsAndLinesAreThoseOfTheVectors() throws {
        let type = try self.type()
        let message = try XCTUnwrap(type["message_px"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(message.count, 10)
        for item in message {
            let factor = try number(item, "factor"), system = try number(item, "system")
            let points = KQTypeScale.messagePoints(base: try number(item, "base"), factor: factor, system: system)
            XCTAssertEqual(points, try number(item, "px"), accuracy: 0.01, "\(item)")
            XCTAssertEqual(KQTypeScale.accessibilityLayout(factor: factor, system: system),
                           item["accessibility_layout"] as? Bool, "\(item)")
        }
        for item in try XCTUnwrap(type["role_px"] as? [[String: Any]]) {
            let points = KQTypeScale.rolePoints(default: try number(item, "default"), factor: try number(item, "factor"),
                                                system: try number(item, "system"))
            XCTAssertEqual(points, try number(item, "px"), accuracy: 0.01, "\(item)")
        }
        for item in try XCTUnwrap(type["line_px"] as? [[String: Any]]) {
            let spacing = try XCTUnwrap(KQTypeScale.Spacing(rawValue: try XCTUnwrap(item["spacing"] as? String)))
            let line = KQTypeScale.line(defaultLine: try number(item, "default_line"),
                                        defaultPoints: try number(item, "default_px"), points: try number(item, "px"),
                                        spacing: spacing)
            XCTAssertEqual(line, try number(item, "line"), accuracy: 0.01, "\(item)")
        }
    }

    func testTheLargestSizeWithTheLargestScaleIsTheClamp() {
        // The largest size with iOS's largest accessibility size (about 3.12 times its body) is the clamp itself.
        let largest = KQTypeScale.size(9, .message)
        XCTAssertEqual(largest, 2)
        XCTAssertEqual(KQTypeScale.messagePoints(base: 16, factor: largest, system: 3.12), 48)
        XCTAssertTrue(KQTypeScale.accessibilityLayout(factor: largest, system: 1))
    }

    func testHeavierIsThatOfTheVectors() throws {
        let weights = try XCTUnwrap(try type()["heavier"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(weights.count, 5)
        for item in weights {
            XCTAssertEqual(KQTypeScale.heavier(try XCTUnwrap(item["weight"] as? Int)), item["heavier"] as? Int)
        }
    }
}
