// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CoreGraphics

/// KHANDAQ (task 48): the heights a log keeps for its rows by the ids of their messages (AirRowHeights): the height a
/// row was shown at, or the guess made for it by its words. Only a height above zero is kept, and only such a one is
/// given back as the guess of a row. A row that stands no height, as a caption folded into its file, is shown 0 or -0
/// high: that height had been kept and given to the table as the guess of the row, and with it the row did not stand
/// as it did once the table laid it out again. Such a row keeps no height now, nor the one it had before, and its words
/// guess it as those of a row never shown; the table lays it out at the height it is given (heightForRowAt).
struct AirKeptRowHeights {
    /// The heights kept at most: past it they all go, and are kept again as the rows are guessed and shown.
    static let keptAtMost = 4_000

    private var heights: [String: CGFloat] = [:]

    /// How many heights are kept.
    var count: Int {
        return heights.count
    }

    /// Whether `height` is kept and given back as a guess: one above zero is; 0, -0 and one under zero are not.
    static func keeps(_ height: CGFloat) -> Bool {
        return height > 0
    }

    /// The row of the message `id` stands `height` high, as it is shown or as it is guessed: kept when it is above
    /// zero; else the row keeps no height at all.
    mutating func keep(_ height: CGFloat, of id: String) {
        guard AirKeptRowHeights.keeps(height) else {
            heights[id] = nil
            return
        }
        if heights.count >= AirKeptRowHeights.keptAtMost, heights[id] == nil {
            heights.removeAll(keepingCapacity: true)
        }
        heights[id] = height
    }

    /// The height kept for the row of the message `id`, as its guess; nil when the row keeps none above zero.
    func height(of id: String) -> CGFloat? {
        guard let height = heights[id], AirKeptRowHeights.keeps(height) else {
            return nil
        }
        return height
    }

    /// Every height kept goes.
    mutating func removeAll() {
        heights.removeAll()
    }
}
