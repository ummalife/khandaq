// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 4): what goes into Saved Messages, in its order. A copy never
/// runs on the main thread: the steps go one at a time on a queue of their own, each with its copy there (into the
/// folder of Saved files, whole or not at all) and its message written on the main thread right after it, so a caption
/// or a text that follows files comes after them, as Android keeps them. A send whose steps still run after 1 s says
/// "Saving to Saved Messages"; one whose copies failed says "Could not save N of M files to Saved Messages".
final class SavedMessagesQueue {
    static let shared = SavedMessagesQueue()

    /// One step of a send: what it copies off the main thread, then what it writes on it.
    struct Step {
        enum Source {
            /// The file at a path: copied, or moved when it is ours to give away (a voice note just recorded).
            case path(String, move: Bool)
            /// Bytes already in memory (a picture made here).
            case data(Data)
            /// Nothing to copy: a text or a caption.
            case none
        }

        let source: Source
        /// The name the file is kept under, after a prefix of its own.
        let fileName: String
        /// On the main thread, in turn: the path of the copy, or nil when it failed; nil too for a step of no file.
        let write: (String?) -> Void

        static func file(_ source: Source, named fileName: String, write: @escaping (String?) -> Void) -> Step {
            return Step(source: source, fileName: fileName, write: write)
        }

        static func text(_ write: @escaping () -> Void) -> Step {
            return Step(source: .none, fileName: "", write: { _ in write() })
        }
    }

    /// After this long a send still copying says so (section 4).
    static let slowAfter: TimeInterval = 1

    private let queue: DispatchQueue
    private let directory: () -> URL?
    private let slowAfter: TimeInterval
    private let copy: (Step.Source, String, URL) -> String?
    /// KHANDAQ (task 18, I9): raised by dropWaiting: a step handed over under an older number neither copies nor
    /// writes. Under generationLock: the queue reads it too.
    private var generation = 0
    private let generationLock = NSLock()

    private var currentGeneration: Int {
        generationLock.lock()
        defer { generationLock.unlock() }
        return generation
    }

    /// `copy` makes the copy of a step on the queue (copyWhole; the tests watch it).
    init(queue: DispatchQueue = DispatchQueue(label: "khandaq.saved-messages", qos: .utility),
         directory: @escaping () -> URL? = ChatInputViewManager.savedFilesDirectory,
         slowAfter: TimeInterval = SavedMessagesQueue.slowAfter,
         copy: @escaping (Step.Source, String, URL) -> String? = SavedMessagesQueue.copyWhole) {
        self.queue = queue
        self.directory = directory
        self.slowAfter = slowAfter
        self.copy = copy
    }

    /// The steps of one send, after those of every send before it. Main thread. `slow` runs once when they still run
    /// after slowAfter; `done` once they all ended, with how many files there were and how many of them failed.
    func run(_ steps: [Step], slow: (() -> Void)? = nil, done: ((_ files: Int, _ failed: Int) -> Void)? = nil) {
        guard !steps.isEmpty else {
            done?(0, 0)
            return
        }
        let tally = Tally()
        let generation = currentGeneration
        let dropped = { [weak self] () -> Bool in
            return self.map { $0.currentGeneration != generation } ?? false
        }
        if let slow = slow {
            DispatchQueue.main.asyncAfter(deadline: .now() + slowAfter) {
                if !tally.ended && !dropped() {
                    slow()
                }
            }
        }
        for step in steps {
            let directory = self.directory
            let copy = self.copy
            queue.async {
                guard !dropped() else {
                    return
                }
                let path: String?
                switch step.source {
                case .none:
                    path = nil
                default:
                    path = directory().flatMap { copy(step.source, step.fileName, $0) }
                }
                DispatchQueue.main.async {
                    guard !dropped() else {
                        // KHANDAQ (task 18, I9): no message keeps the copy of a step dropped while it copied.
                        if let path = path {
                            try? FileManager.default.removeItem(atPath: path)
                        }
                        return
                    }
                    if case .none = step.source {
                    } else {
                        tally.files += 1
                        if path == nil {
                            tally.failed += 1
                        }
                    }
                    step.write(path)
                }
            }
        }
        queue.async {
            DispatchQueue.main.async {
                tally.ended = true
                guard !dropped() else {
                    return
                }
                done?(tally.files, tally.failed)
            }
        }
    }

    /// KHANDAQ (task 18, I9): another space opens: the steps of the closed one that have not started neither copy nor
    /// write, none of its steps writes its message any more, and its sends say nothing. Main thread.
    func dropWaiting() {
        generationLock.lock()
        generation += 1
        generationLock.unlock()
    }

    /// Runs `block` on the main thread once every step handed over before it has written. Main thread.
    func afterAll(_ block: @escaping () -> Void) {
        queue.async {
            DispatchQueue.main.async(execute: block)
        }
    }

    /// The copy of `source` in `directory`, under a name of its own: written beside it first and moved onto that name
    /// once whole, so the folder never holds a part. Nil when it failed; what it wrote is gone then. Off the main
    /// thread.
    static func copyWhole(_ source: Step.Source, fileName: String, into directory: URL) -> String? {
        let manager = FileManager.default
        let destination = directory.appendingPathComponent("\(UUID().uuidString)_\(fileName)")
        let part = directory.appendingPathComponent(".\(UUID().uuidString).part")
        do {
            switch source {
            case .none:
                return nil
            case let .path(path, move):
                if move, (try? manager.moveItem(atPath: path, toPath: destination.path)) != nil {
                    return destination.path
                }
                try manager.copyItem(atPath: path, toPath: part.path)
                if move {
                    try? manager.removeItem(atPath: path)
                }
            case let .data(data):
                try data.write(to: part)
            }
            try manager.moveItem(at: part, to: destination)
            return destination.path
        }
        catch {
            try? manager.removeItem(at: part)
            return nil
        }
    }

    /// KHANDAQ (task 14, docs/LARGE-FILES.md sections 2 and 4): the steps of a send whose copies have room, counted
    /// together in their order, and the words of the files that have not ("Not enough space: ..."), which are refused
    /// at once, before anything of them is written. A file moved into place takes no room of its own; a step of no
    /// file stays.
    static func withRoom(_ steps: [Step],
                         freeBytes: Int64? = AirFileLimits.freeBytes()) -> (kept: [Step], refused: [String]) {
        var kept: [Step] = []
        var refused: [String] = []
        var copied: Int64 = 0
        for step in steps {
            let bytes: Int64
            switch step.source {
            case .none, .path(_, move: true):
                bytes = 0
            case let .path(path, move: false):
                bytes = AirFileLimits.byteCount(atPath: path) ?? 0
            case let .data(data):
                bytes = Int64(data.count)
            }
            if bytes > 0, let words = AirFileLimits.noRoomText(name: step.fileName, sizeBytes: copied + bytes,
                                                                 freeBytes: freeBytes) {
                refused.append(words)
                continue
            }
            copied += bytes
            kept.append(step)
        }
        return (kept, refused)
    }

    /// "Could not save 1 of 2 files to Saved Messages", the words Android and the desktop say.
    static func failedText(failed: Int, of files: Int) -> String {
        return String(localized: "air_saved_failed_format", failed, files)
    }

    /// What a send counted, on the main thread.
    private final class Tally {
        var files = 0
        var failed = 0
        var ended = false
    }
}
