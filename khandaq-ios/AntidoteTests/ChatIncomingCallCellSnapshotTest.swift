// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
@testable import Antidote

/// A call from the other person as a bubble (owner, 01.12.2026, bubbles): the phone glyph on its plate, "Call, 2:17" in tabular
/// figures or the call nobody answered, and the time.
class ChatIncomingCallCellSnapshotTest: CellSnapshotTest {
    override func setUp() {
        super.setUp()
    }

    func testAnsweredCall() {
        let model = ChatIncomingCallCellModel()
        model.timeText = "9:41"
        model.callDuration = 137
        model.answered = true

        verifyRow {
            let cell = ChatIncomingCallCell()
            cell.setupWithTheme(theme, model: model)
            return cell
        }
    }

    func testNonAnsweredCall() {
        let model = ChatIncomingCallCellModel()
        model.timeText = "9:41"
        model.callDuration = 137
        model.answered = false

        verifyRow {
            let cell = ChatIncomingCallCell()
            cell.setupWithTheme(theme, model: model)
            return cell
        }
    }
}
