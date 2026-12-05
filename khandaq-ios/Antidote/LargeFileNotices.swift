// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): the notice for old members that a member's BEGIN of v2
/// names, by its hash: a group text that reads like one is hidden when its BEGIN came before it or within 10 s after
/// it, and shown 10 s after it came otherwise, its alert with it; one that history sync brings is hidden when its BEGIN
/// came, in this run or one before (Android LargeFileNotices, the desktop's Air::LargeFiles::NoticeBook). Main thread.
final class LargeFileNotices {
    enum Fate: Equatable {
        case show
        case hide
        /// Held for its BEGIN, until noticeHoldMs after it came (release).
        case hold
    }

    /// The BEGINs of this run kept with their time, the newest; those of a run before are asked of `storedHas`.
    static let remembered = 512

    private var begins: [String: Int64] = [:]
    private var order: [String] = []
    /// Whether a run before kept the BEGIN of this key, and keeping one for the runs after.
    var storedHas: ((String) -> Bool)?
    var store: ((String) -> Void)?

    /// The clock of the texts and the BEGINs: milliseconds since 1970, as the group callback stamps a text.
    static func nowMs() -> Int64 {
        return Int64(Date().timeIntervalSince1970 * 1000)
    }

    /// KHANDAQ (task 14, part 2): the words of the notice of a file of ours of v2, as every client words it in the
    /// language of its app: "\u{2068}course.mp4\u{2069} (1.2 GB): update Khandaq to get this file.". Any thread.
    static func noticeText(fileName: String, bytes: Int64) -> String {
        return String(localized: "air_large_file_notice_format",
                      NameDisplay.isolate(NameDisplay.fileName(fileName)), AirByteSize.text(bytes))
    }

    /// The key of a notice: the group (its chat id), the sender's key in it, and the notice's hash.
    static func key(group: String, sender: String, noticeHash: Data) -> String {
        return group.lowercased() + "|" + sender.lowercased() + "|" + noticeHash.map { String(format: "%02x", $0) }.joined()
    }

    /// Whether a group text reads like the notice in any language: a name isolated (U+2068 before U+2069) and
    /// "Khandaq", as Android reads it (LargeFileNotices.looksLikeNotice). Only such a text is held for its BEGIN.
    static func looksLikeNotice(_ text: String) -> Bool {
        guard let start = text.firstIndex(of: "\u{2068}"), let end = text[start...].firstIndex(of: "\u{2069}") else {
            return false
        }
        return end > start && text.contains("Khandaq")
    }

    /// A BEGIN of v2 named the notice of `key` at `atMs`.
    func beginCame(_ key: String, atMs: Int64) {
        guard begins[key] == nil else {
            return
        }
        begins[key] = atMs
        order.append(key)
        while order.count > Self.remembered {
            begins[order.removeFirst()] = nil
        }
        store?(key)
    }

    /// A group text of `key` came at `atMs`: shown, hidden, or held for its BEGIN.
    func textCame(_ key: String, text: String, atMs: Int64) -> Fate {
        guard Self.looksLikeNotice(text) else {
            return .show
        }
        return LargeFileRules.noticeShownAt(textAtMs: atMs, beginAtMs: beginAt(key)) == nil ? .hide : .hold
    }

    /// A text held, noticeHoldMs after `textAtMs`: hidden when its BEGIN came meanwhile.
    func release(_ key: String, textAtMs: Int64) -> Fate {
        return LargeFileRules.noticeShownAt(textAtMs: textAtMs, beginAtMs: beginAt(key)) == nil ? .hide : .show
    }

    /// A text history sync brings: hidden when its BEGIN came, also in a run before.
    func syncedTextCame(_ key: String, text: String) -> Fate {
        guard Self.looksLikeNotice(text) else {
            return .show
        }
        return beginAt(key) != nil ? .hide : .show
    }

    /// When the BEGIN of `key` came: its time in this run, 0 for one of a run before, nil while none did.
    private func beginAt(_ key: String) -> Int64? {
        if let at = begins[key] {
            return at
        }
        return storedHas?(key) == true ? 0 : nil
    }
}
