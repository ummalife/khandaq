// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (wave 1, 30.11.2026): the photos and videos of one Send in a group, up to ten (owner: "only one photo at a
/// time can be sent now"), as Android sends them (OutgoingAttachmentQueue.stageGroupBatch):
/// - one after another, in the order they were picked: an item is prepared (a photo encoded, a video prepared) and
///   handed to the core only once the one before it was, so the feed and the members get them in that order;
/// - one message_out for the whole send;
/// - one caption, with the last file that went. Its rows are written under that file as soon as the file was handed
///   over, held, and let go once its offer went (or it waits for the group, or it failed), as Android's
///   GroupCaptionHold does: the sender sees the caption at once, the members get it right after the last offer.
/// There is no album on the wire yet: the members get the files and the caption as they get them today.
/// Main queue. The batch keeps itself while its steps run.
final class GroupMediaBatch {
    /// What became of an item handed to `Steps.stage`.
    enum Staged {
        /// Its file's row is written and the core has it.
        case staged
        /// This item does not go (its photo could not be encoded, its video prepared); the next one does.
        case skipped
        /// Neither this item nor the rest go, and the caption only under a file that went: the person called it off,
        /// the screen is gone, or the core refused the file on the spot for the group (we left it, it is gone, we may
        /// not send there) or for this device (it could not be moved into its place or sealed), and in a forward for
        /// any cause. KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): a caption as a text would meet the same refusal, and
        /// the one alert of the file says why.
        case stopped
        /// Neither this item nor the rest go: the file was refused for its size, its own cause. KHANDAQ (task 50,
        /// docs/LONG-TEXTS.md 7.1): the caption still goes, as a text of ours, when no file went (Steps.sendText).
        case refused
    }

    struct Steps {
        /// Prepares item `index` and hands its file to the core, with `replyHeader` when it has one. `staged` runs
        /// once, on the main queue; `settled` runs once on the main queue after `.staged`, when the file's offer went,
        /// it waits for the group, or it failed.
        let stage: (_ index: Int,
                    _ replyHeader: String?,
                    _ staged: @escaping (Staged) -> Void,
                    _ settled: @escaping () -> Void) -> Void
        /// Writes the caption's rows now, held: their identifiers, or nil when they could not be written. KHANDAQ (task
        /// 50, MSG-44, docs/LONG-TEXTS.md 7.1): the core dates them 1 + j ms after the row of the file of ours it was
        /// handed last in the group.
        let holdCaption: (_ caption: String) -> [String]?
        /// Lets the held rows go.
        let releaseCaption: (_ identifiers: [String]) -> Void
        /// Sends the caption now, as a caption of the file before it, when its rows could not be written held.
        let sendCaption: (_ caption: String) -> Void
        let playSent: () -> Void
        /// KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): sends the caption as a text of ours with no file, whole
        /// (GroupWholeSend), when no file of the send went; nil sends it as sendCaption does.
        var sendText: ((_ text: String) -> Void)? = nil
        /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): the send ended, its caption written, held, sent or let
        /// wait for its last file, or none; once, on the main queue.
        var ended: (() -> Void)? = nil
    }

    private enum CaptionState {
        case none
        /// Written and held: let go when the last file settles.
        case held([String])
        /// Could not be written ahead: sent when the last file settles.
        case waiting(String)
        case done
    }

    let count: Int
    private let caption: String
    private let steps: Steps
    private var replyHeader: String?
    private var next = 0
    private var stopped = false
    /// A file was refused for its size: the batch stopped, but not at the person's word nor for the group.
    private var refused = false
    private var started = false
    private var lastStaged: Int?
    private var settled = Set<Int>()
    private var captionState = CaptionState.none
    /// Keeps the batch while an item is being staged.
    private var keptSelf: GroupMediaBatch?

    init(count: Int, caption: String, replyHeader: String?, steps: Steps) {
        self.count = count
        self.caption = caption.trimmingCharacters(in: .whitespacesAndNewlines)
        self.replyHeader = replyHeader
        self.steps = steps
    }

    /// Plays message_out once and stages the first item; does nothing for an empty batch or a second time.
    func start() {
        guard !started, count > 0 else {
            return
        }
        started = true
        keptSelf = self
        steps.playSent()
        stageNext()
    }

    private func stageNext() {
        guard !stopped, next < count else {
            finish()
            return
        }
        let index = next
        next += 1
        var answered = false
        steps.stage(index, replyHeader, { [self] result in
            guard !answered else {
                return
            }
            answered = true
            didStage(index, result)
        }, { [self] in
            didSettle(index)
        })
    }

    private func didStage(_ index: Int, _ result: Staged) {
        switch result {
        case .staged:
            // The first file that went answers the reply; the rest go without it.
            replyHeader = nil
            lastStaged = index
        case .skipped:
            break
        case .stopped:
            stopped = true
        case .refused:
            stopped = true
            refused = true
        }
        stageNext()
    }

    private func didSettle(_ index: Int) {
        guard settled.insert(index).inserted, index == lastStaged, next >= count || stopped else {
            return
        }
        switch captionState {
        case .held(let identifiers):
            captionState = .done
            steps.releaseCaption(identifiers)
        case .waiting(let text):
            captionState = .done
            steps.sendCaption(text)
        case .none, .done:
            break
        }
    }

    private func finish() {
        keptSelf = nil
        defer {
            steps.ended?()
        }
        guard !caption.isEmpty, case .none = captionState else {
            return
        }
        guard let last = lastStaged else {
            // Nothing went: the words still do, as a text of ours, when the send went to its end or a file was refused
            // for its size (as Android sends a caption whose files were all refused); not when it was stopped, by the
            // person, the screen or a refusal on the spot for the group or this device.
            captionState = .done
            if !stopped || refused {
                (steps.sendText ?? steps.sendCaption)(caption)
            }
            return
        }
        // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): written as the caption of its file, which the core dates
        // right after it, also when that file settled already: then let go at once.
        if let identifiers = steps.holdCaption(caption), !identifiers.isEmpty {
            if settled.contains(last) {
                captionState = .done
                steps.releaseCaption(identifiers)
            }
            else {
                captionState = .held(identifiers)
            }
        }
        else if settled.contains(last) {
            captionState = .done
            steps.sendCaption(caption)
        }
        else {
            captionState = .waiting(caption)
        }
    }
}
